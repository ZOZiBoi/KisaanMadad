"""Email OTP sign-in, JWT access tokens, rotating refresh tokens, and the /me profile."""
from datetime import datetime, timedelta, timezone
import hashlib
import hmac
import logging
import secrets
from typing import Literal

from email_validator import EmailNotValidError, validate_email
from fastapi import APIRouter, Depends, Request, Response
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
import jwt
from pydantic import BaseModel, Field
from sqlalchemy import func, select
from sqlalchemy.orm import Session

from .config import settings
from .db import OtpRequest, Policymaker, RefreshToken, as_utc, get_session, utcnow
from .errors import ApiError
from .mailer import send_otp_email

log = logging.getLogger("kisaanmadad.auth")
router = APIRouter()
_bearer = HTTPBearer(auto_error=False)


# ---------------------------------------------------------------------------------------------
# Schemas
# ---------------------------------------------------------------------------------------------

class OtpRequestIn(BaseModel):
    email: str = Field(max_length=254)


class OtpVerifyIn(BaseModel):
    request_id: str
    email: str = Field(max_length=254)
    code: str = Field(pattern=r"^\d{6}$")


class RefreshIn(BaseModel):
    refresh_token: str


class ConsentIn(BaseModel):
    pii: bool


class ProfileIn(BaseModel):
    name: str | None = Field(default=None, max_length=120)
    designation: str | None = Field(default=None, max_length=100)
    department: str | None = Field(default=None, max_length=150)
    district_id: str | None = Field(default=None, max_length=64)
    jurisdiction_ha: float | None = Field(default=None, ge=0)
    pref_language: Literal["en", "ur"] | None = None
    share_location: bool | None = None
    location_lat: float | None = Field(default=None, ge=-90, le=90)
    location_long: float | None = Field(default=None, ge=-180, le=180)
    consent: ConsentIn | None = None


# ---------------------------------------------------------------------------------------------
# Helpers
# ---------------------------------------------------------------------------------------------

def _normalize_email(raw):
    try:
        return validate_email(raw.strip(), check_deliverability=False).normalized.casefold()
    except EmailNotValidError as error:
        raise ApiError(400, "EMAIL_INVALID", str(error)) from error


def _hash_code(request_id, code):
    return hmac.new(settings.jwt_secret.encode(), f"{request_id}:{code}".encode(), hashlib.sha256).hexdigest()


def _hash_token(token):
    return hashlib.sha256(token.encode()).hexdigest()


def _issue_tokens(session, user):
    now = utcnow()
    access_token = jwt.encode(
        {
            "sub": user.policymaker_id,
            "type": "access",
            "iat": now,
            "exp": now + timedelta(minutes=settings.access_token_minutes),
        },
        settings.jwt_secret,
        algorithm="HS256",
    )
    refresh_token = secrets.token_urlsafe(48)
    session.add(RefreshToken(
        token_hash=_hash_token(refresh_token),
        policymaker_id=user.policymaker_id,
        expires_at=now + timedelta(days=settings.refresh_token_days),
    ))
    return {
        "access_token": access_token,
        "refresh_token": refresh_token,
        "token_type": "bearer",
        "expires_in": settings.access_token_minutes * 60,
    }


def profile_json(user):
    return {
        "policymaker_id": user.policymaker_id,
        "email": user.email,
        "name": user.name,
        "designation": user.designation,
        "department": user.department,
        "district_id": user.district_id,
        "jurisdiction_ha": user.jurisdiction_ha,
        "pref_language": user.pref_language,
        "share_location": user.share_location,
        "location_lat": user.location_lat if user.share_location else None,
        "location_long": user.location_long if user.share_location else None,
        "consent": {
            "pii": user.consent_accepted_at is not None,
            "accepted_at": as_utc(user.consent_accepted_at).isoformat() if user.consent_accepted_at else None,
        },
    }


def _is_profile_complete(user):
    return user.consent_accepted_at is not None and bool(user.name)


def current_user(
    credentials: HTTPAuthorizationCredentials | None = Depends(_bearer),
    session: Session = Depends(get_session),
):
    """Dependency for routes that require a signed-in policymaker."""
    if credentials is None:
        raise ApiError(401, "UNAUTHORIZED", "Missing bearer token", headers={"WWW-Authenticate": "Bearer"})
    try:
        claims = jwt.decode(credentials.credentials, settings.jwt_secret, algorithms=["HS256"])
    except jwt.ExpiredSignatureError as error:
        raise ApiError(401, "TOKEN_EXPIRED", "Access token expired", headers={"WWW-Authenticate": "Bearer"}) from error
    except jwt.InvalidTokenError as error:
        raise ApiError(401, "UNAUTHORIZED", "Invalid access token", headers={"WWW-Authenticate": "Bearer"}) from error
    user = session.get(Policymaker, claims.get("sub")) if claims.get("type") == "access" else None
    if user is None:
        raise ApiError(401, "UNAUTHORIZED", "Unknown user", headers={"WWW-Authenticate": "Bearer"})
    return user


# ---------------------------------------------------------------------------------------------
# Routes
# ---------------------------------------------------------------------------------------------

@router.post("/auth/otp/request")
def request_otp(body: OtpRequestIn, request: Request, session: Session = Depends(get_session)):
    email = _normalize_email(body.email)
    ip = request.client.host if request.client else None
    now = utcnow()
    hour_ago = now - timedelta(hours=1)

    latest = session.scalars(
        select(OtpRequest).where(OtpRequest.email == email).order_by(OtpRequest.created_at.desc()).limit(1)
    ).first()
    if latest is not None:
        wait = settings.otp_resend_seconds - (now - as_utc(latest.created_at)).total_seconds()
        if wait > 0:
            retry_after = int(wait) + 1
            raise ApiError(429, "OTP_RESEND_TOO_SOON", "Wait before requesting another code",
                           {"retry_after": retry_after}, headers={"Retry-After": str(retry_after)})
    for column, value in ((OtpRequest.email, email), (OtpRequest.requester_ip, ip)):
        if value is None:
            continue
        recent = session.scalar(
            select(func.count()).select_from(OtpRequest).where(column == value, OtpRequest.created_at >= hour_ago)
        )
        if recent >= settings.otp_max_per_hour:
            raise ApiError(429, "OTP_RATE_LIMITED", "Too many codes requested; try again later",
                           {"retry_after": 3600}, headers={"Retry-After": "3600"})

    # Only the newest code for an address stays valid.
    for previous in session.scalars(
        select(OtpRequest).where(OtpRequest.email == email, OtpRequest.consumed.is_(False))
    ):
        previous.consumed = True

    request_id = f"otp_{secrets.token_urlsafe(16)}"
    code = f"{secrets.randbelow(1_000_000):06d}"
    try:
        send_otp_email(email, code, settings.otp_ttl_seconds // 60)
    except Exception as error:  # SMTP failures surface as one stable API error
        log.exception("OTP email delivery failed for %s", email)
        session.rollback()
        raise ApiError(502, "OTP_DELIVERY_FAILED", "Could not send the verification email") from error

    session.add(OtpRequest(
        request_id=request_id,
        email=email,
        code_hash=_hash_code(request_id, code),
        created_at=now,
        expires_at=now + timedelta(seconds=settings.otp_ttl_seconds),
        requester_ip=ip,
    ))
    session.commit()
    return {"request_id": request_id, "expires_in": settings.otp_ttl_seconds, "resend_after": settings.otp_resend_seconds}


@router.post("/auth/otp/verify")
def verify_otp(body: OtpVerifyIn, session: Session = Depends(get_session)):
    email = _normalize_email(body.email)
    otp = session.get(OtpRequest, body.request_id)
    if otp is None or otp.email != email or otp.consumed:
        raise ApiError(400, "OTP_INVALID", "This code is not valid; request a new one")
    if as_utc(otp.expires_at) <= utcnow():
        raise ApiError(400, "OTP_EXPIRED", "This code has expired; request a new one")
    if otp.attempts >= settings.otp_max_attempts:
        raise ApiError(429, "OTP_TOO_MANY_ATTEMPTS", "Too many incorrect attempts; request a new code")
    if not hmac.compare_digest(otp.code_hash, _hash_code(otp.request_id, body.code)):
        otp.attempts += 1
        session.commit()
        remaining = max(0, settings.otp_max_attempts - otp.attempts)
        raise ApiError(400, "OTP_INVALID", "Incorrect code", {"attempts_remaining": remaining})

    otp.consumed = True
    user = session.scalars(select(Policymaker).where(Policymaker.email == email)).first()
    if user is None:
        user = Policymaker(email=email)
        session.add(user)
        session.flush()
    tokens = _issue_tokens(session, user)
    session.commit()
    is_new_user = not _is_profile_complete(user)
    return {**tokens, "is_new_user": is_new_user, "policymaker": None if is_new_user else profile_json(user)}


DEMO_PROFILE = {
    "name": "Demo Officer",
    "designation": "Deputy Director, Planning",
    "department": "Agriculture Department, Punjab",
    "district_id": "faisalabad",
    "jurisdiction_ha": 12500.0,
}


@router.post("/auth/demo")
def demo_sign_in(session: Session = Depends(get_session)):
    """Sign in to the demo account without an emailed code. Only when KISAANMADAD_DEMO_MODE is on."""
    if not settings.demo_mode:
        raise ApiError(404, "DEMO_DISABLED", "Demo mode is not enabled on this server")
    email = _normalize_email(settings.demo_email)
    user = session.scalars(select(Policymaker).where(Policymaker.email == email)).first()
    if user is None:
        user = Policymaker(email=email)
        session.add(user)
    for key, value in DEMO_PROFILE.items():
        if getattr(user, key) is None:
            setattr(user, key, value)
    if user.consent_accepted_at is None:
        user.consent_accepted_at = utcnow()
    session.flush()
    tokens = _issue_tokens(session, user)
    session.commit()
    log.info("Demo sign-in as %s", email)
    return {**tokens, "is_new_user": False, "policymaker": profile_json(user)}


@router.post("/auth/refresh")
def refresh(body: RefreshIn, session: Session = Depends(get_session)):
    stored = session.get(RefreshToken, _hash_token(body.refresh_token))
    if stored is None or stored.revoked or as_utc(stored.expires_at) <= utcnow():
        raise ApiError(401, "REFRESH_INVALID", "Refresh token is invalid or expired; sign in again")
    user = session.get(Policymaker, stored.policymaker_id)
    if user is None:
        raise ApiError(401, "REFRESH_INVALID", "Unknown user; sign in again")
    stored.revoked = True  # rotate on every use
    tokens = _issue_tokens(session, user)
    session.commit()
    return tokens


@router.post("/auth/logout", status_code=204)
def logout(body: RefreshIn, session: Session = Depends(get_session)):
    stored = session.get(RefreshToken, _hash_token(body.refresh_token))
    if stored is not None and not stored.revoked:
        stored.revoked = True
        session.commit()
    return Response(status_code=204)


@router.get("/me")
def get_me(user: Policymaker = Depends(current_user)):
    return profile_json(user)


@router.put("/me")
def put_me(body: ProfileIn, user: Policymaker = Depends(current_user), session: Session = Depends(get_session)):
    # current_user and this route share the request's session, so `user` is already attached.
    if user.consent_accepted_at is None:
        if body.consent is None or not body.consent.pii:
            raise ApiError(400, "CONSENT_REQUIRED", "Consent to store profile data is required")
        if not (body.name or "").strip():
            raise ApiError(400, "NAME_REQUIRED", "Name is required to create a profile")
        user.consent_accepted_at = datetime.now(timezone.utc)

    updates = body.model_dump(exclude_unset=True, exclude={"consent"})
    for key, value in updates.items():
        if value is None and key in {"pref_language", "share_location"}:
            continue
        if isinstance(value, str):
            value = value.strip() or None
        setattr(user, key, value)
    if not user.share_location:
        user.location_lat = user.location_long = None
    session.commit()
    return profile_json(user)
