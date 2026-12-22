"""Device sessions, household invites, review undo, job priority, finished books.

Revision ID: 0010
Revises: 0009
"""

import sqlalchemy as sa
from alembic import op

revision = "0010"
down_revision = "0009"
branch_labels = None
depends_on = None

TS = sa.DateTime(timezone=True)


def upgrade() -> None:
    op.create_table(
        "invites",
        sa.Column("id", sa.Uuid(), nullable=False),
        sa.Column("code_hash", sa.String(64), nullable=False),
        sa.Column("created_by", sa.Uuid(), nullable=False),
        sa.Column("created_at", TS, nullable=False),
        sa.Column("expires_at", TS, nullable=False),
        sa.Column("used_at", TS, nullable=True),
        sa.Column("used_by", sa.Uuid(), nullable=True),
        sa.ForeignKeyConstraint(["created_by"], ["users.id"], ondelete="CASCADE"),
        sa.ForeignKeyConstraint(["used_by"], ["users.id"], ondelete="SET NULL"),
        sa.PrimaryKeyConstraint("id"),
        sa.UniqueConstraint("code_hash"),
    )
    op.create_table(
        "system_state",
        sa.Column("key", sa.String(64), nullable=False),
        sa.Column("value", sa.JSON(), nullable=False),
        sa.Column("updated_at", TS, nullable=False),
        sa.PrimaryKeyConstraint("key"),
    )
    with op.batch_alter_table("users") as t:
        t.add_column(
            sa.Column("is_owner", sa.Boolean(), nullable=False, server_default=sa.false())
        )
    # Until now the only account that could exist was the owner's.
    op.execute(
        "UPDATE users SET is_owner = true WHERE id = "
        "(SELECT id FROM users ORDER BY created_at LIMIT 1)"
    )
    with op.batch_alter_table("refresh_tokens") as t:
        t.add_column(sa.Column("family_id", sa.Uuid(), nullable=True))
        t.add_column(sa.Column("rotated_at", TS, nullable=True))
        t.create_index("ix_refresh_tokens_family_id", ["family_id"])
    with op.batch_alter_table("ai_usage") as t:
        t.create_index("ix_ai_usage_user_created", ["user_id", "created_at"])
    with op.batch_alter_table("vocabulary") as t:
        t.add_column(sa.Column("introduced_at", TS, nullable=True))
        t.create_index("ix_vocabulary_introduced_at", ["introduced_at"])
    op.execute(
        "UPDATE vocabulary SET introduced_at = (SELECT MIN(r.reviewed_at) FROM vocabulary_reviews r "
        "WHERE r.vocabulary_id = vocabulary.id)"
    )
    with op.batch_alter_table("vocabulary_reviews") as t:
        t.add_column(sa.Column("client_id", sa.String(64), nullable=True))
        t.add_column(sa.Column("before", sa.JSON(), nullable=False, server_default="{}"))
        t.create_unique_constraint("uq_vocabulary_reviews_user_client", ["user_id", "client_id"])
    with op.batch_alter_table("jobs") as t:
        t.add_column(sa.Column("priority", sa.Integer(), nullable=False, server_default="0"))
    with op.batch_alter_table("reading_progress") as t:
        t.add_column(sa.Column("finished_at", TS, nullable=True))
    op.execute("UPDATE reading_progress SET finished_at = updated_at WHERE percent >= 0.98")


def downgrade() -> None:
    with op.batch_alter_table("reading_progress") as t:
        t.drop_column("finished_at")
    with op.batch_alter_table("jobs") as t:
        t.drop_column("priority")
    with op.batch_alter_table("vocabulary_reviews") as t:
        t.drop_constraint("uq_vocabulary_reviews_user_client", type_="unique")
        t.drop_column("before")
        t.drop_column("client_id")
    with op.batch_alter_table("vocabulary") as t:
        t.drop_index("ix_vocabulary_introduced_at")
        t.drop_column("introduced_at")
    with op.batch_alter_table("ai_usage") as t:
        t.drop_index("ix_ai_usage_user_created")
    with op.batch_alter_table("refresh_tokens") as t:
        t.drop_index("ix_refresh_tokens_family_id")
        t.drop_column("rotated_at")
        t.drop_column("family_id")
    with op.batch_alter_table("users") as t:
        t.drop_column("is_owner")
    op.drop_table("system_state")
    op.drop_table("invites")
