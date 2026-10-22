"""CNN-LSTM quantile model for the next reported mandi observation."""
import torch
from torch import nn


class CNNLSTMQuantile(nn.Module):
    def __init__(self, market_count, commodity_count, crop_count, hidden_size=32):
        super().__init__()
        self.market_embedding = nn.Embedding(market_count, 8)
        self.commodity_embedding = nn.Embedding(commodity_count, 6)
        self.crop_embedding = nn.Embedding(crop_count, 3)
        self.conv = nn.Sequential(
            nn.Conv1d(2, 16, kernel_size=3, padding=1),
            nn.ReLU(),
            nn.Conv1d(16, 16, kernel_size=3, padding=1),
            nn.ReLU(),
        )
        self.lstm = nn.LSTM(input_size=16, hidden_size=hidden_size, batch_first=True)
        self.head = nn.Sequential(
            nn.Linear(hidden_size + 8 + 6 + 3 + 2, 48),
            nn.ReLU(),
            nn.Dropout(0.10),
            nn.Linear(48, 3),
        )

    def forward(self, sequence, market_id, commodity_id, crop_id, season):
        x = self.conv(sequence.transpose(1, 2)).transpose(1, 2)
        _, (hidden, _) = self.lstm(x)
        static = torch.cat((
            hidden[-1],
            self.market_embedding(market_id),
            self.commodity_embedding(commodity_id),
            self.crop_embedding(crop_id),
            season,
        ), dim=1)
        raw = self.head(static)
        center = raw[:, 1]
        lower = center - torch.nn.functional.softplus(raw[:, 0])
        upper = center + torch.nn.functional.softplus(raw[:, 2])
        return torch.stack((lower, center, upper), dim=1)
