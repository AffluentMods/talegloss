"""stop reason on every ai_usage row

Revision ID: 0009
Revises: 0008
Create Date: 2026-12-03
"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

revision: str = "0009"
down_revision: str | None = "0008"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    # Why each reply ended (end_turn, max_tokens, refusal, ...), including successful ones.
    op.add_column(
        "ai_usage",
        sa.Column("stop_reason", sa.String(32), nullable=False, server_default=""),
    )


def downgrade() -> None:
    op.drop_column("ai_usage", "stop_reason")
