"""CNN-LSTM quantile model for the next reported mandi observation."""
import torch
from torch import nn


class CNNLSTMQuantile(nn.Module):
    """Sequence of recent reports -> p10/p50/p90 of the next report's log change.

    `sequence_channels` are per-report inputs (own log price relative to the latest report and
    the gap in days, plus optional cross-market channels). `static_features` are per-forecast
    inputs (optional cross-market and weather features) joined to the embeddings.
    """

    def __init__(self, market_count, commodity_count, crop_count, hidden_size=32, sequence_channels=2, static_features=0):
        super().__init__()
        self.static_features = static_features
        self.market_embedding = nn.Embedding(market_count, 8)
        self.commodity_embedding = nn.Embedding(commodity_count, 6)
        self.crop_embedding = nn.Embedding(crop_count, 3)
        self.conv = nn.Sequential(
            nn.Conv1d(sequence_channels, 16, kernel_size=3, padding=1),
            nn.ReLU(),
            nn.Conv1d(16, 16, kernel_size=3, padding=1),
            nn.ReLU(),
        )
        self.lstm = nn.LSTM(input_size=16, hidden_size=hidden_size, batch_first=True)
        self.head = nn.Sequential(
            nn.Linear(hidden_size + 8 + 6 + 3 + 2 + static_features, 48),
            nn.ReLU(),
            nn.Dropout(0.10),
            nn.Linear(48, 3),
        )

    def forward(self, sequence, market_id, commodity_id, crop_id, season, static=None):
        x = self.conv(sequence.transpose(1, 2)).transpose(1, 2)
        _, (hidden, _) = self.lstm(x)
        parts = [
            hidden[-1],
            self.market_embedding(market_id),
            self.commodity_embedding(commodity_id),
            self.crop_embedding(crop_id),
            season,
        ]
        if self.static_features:
            parts.append(static)
        raw = self.head(torch.cat(parts, dim=1))
        center = raw[:, 1]
        lower = center - torch.nn.functional.softplus(raw[:, 0])
        upper = center + torch.nn.functional.softplus(raw[:, 2])
        return torch.stack((lower, center, upper), dim=1)


class OutlookCNNLSTM(nn.Module):
    """Long-range outlook: 52 weekly steps x (own, Punjab, mask) -> p10/p50/p90 per horizon.

    Trained by scripts/train_outlook.py (1/3/6/12 months). Static inputs are seasonality, own and
    Punjab changes, and optionally NASA POWER / FAO-56 belt anomalies.
    """

    def __init__(self, market_count, commodity_count, static_features, horizons=4):
        super().__init__()
        self.horizons = horizons
        self.market = nn.Embedding(market_count, 8)
        self.commodity = nn.Embedding(commodity_count, 4)
        self.conv = nn.Sequential(nn.Conv1d(3, 16, 3, padding=1), nn.ReLU(), nn.Conv1d(16, 16, 3, padding=1), nn.ReLU())
        self.lstm = nn.LSTM(16, 32, batch_first=True)
        self.head = nn.Sequential(nn.Linear(32 + 8 + 4 + static_features, 64), nn.ReLU(), nn.Dropout(0.2), nn.Linear(64, horizons * 3))

    def forward(self, sequence, market, commodity, static):
        x = self.conv(sequence.transpose(1, 2)).transpose(1, 2)
        _, (hidden, _) = self.lstm(x)
        raw = self.head(torch.cat((hidden[-1], self.market(market), self.commodity(commodity), static), dim=1)).view(-1, self.horizons, 3)
        mid = raw[:, :, 1]
        return torch.stack((mid - nn.functional.softplus(raw[:, :, 0]), mid, mid + nn.functional.softplus(raw[:, :, 2])), dim=2)
