"""OTP delivery by email.

With ``KISAANMADAD_SMTP_HOST`` set, codes are sent over SMTP (e.g. Gmail with an app password).
Without it, the code is logged to the server console so the login flow can be tested locally.
"""
from email.message import EmailMessage
import logging
import smtplib

from .config import settings

log = logging.getLogger("kisaanmadad.mailer")


def send_otp_email(recipient, code, ttl_minutes):
    if not settings.smtp_host:
        log.warning("SMTP not configured; OTP for %s is %s", recipient, code)
        return

    message = EmailMessage()
    message["Subject"] = f"KisaanMadad sign-in code: {code}"
    message["From"] = settings.mail_from or settings.smtp_username
    message["To"] = recipient
    message.set_content(
        f"Your KisaanMadad verification code is {code}.\n\n"
        f"It expires in {ttl_minutes} minutes. If you did not request it, ignore this email."
    )

    smtp_class = smtplib.SMTP_SSL if settings.smtp_use_ssl else smtplib.SMTP
    with smtp_class(settings.smtp_host, settings.smtp_port, timeout=15) as smtp:
        if not settings.smtp_use_ssl:
            smtp.starttls()
        if settings.smtp_username:
            smtp.login(settings.smtp_username, settings.smtp_password or "")
        smtp.send_message(message)
