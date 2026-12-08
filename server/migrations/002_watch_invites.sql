-- Migration 002: Watch Party Friend Invitations
-- Lightweight 2-hour ephemeral invitation rows for Watch Party rooms.

CREATE TABLE IF NOT EXISTS watch_invites (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  room_id TEXT NOT NULL,
  sender_id TEXT NOT NULL,
  receiver_id TEXT NOT NULL,
  media_id TEXT NOT NULL,
  media_type TEXT NOT NULL CHECK(media_type IN ('anime', 'series', 'movie')),
  title TEXT NOT NULL,
  episode_label TEXT,
  episode_number INTEGER,
  source_id TEXT,
  poster_url TEXT,
  created_at INTEGER NOT NULL,
  expires_at INTEGER NOT NULL,
  UNIQUE(room_id, receiver_id)
);

CREATE INDEX IF NOT EXISTS idx_watch_invites_receiver_expires
  ON watch_invites (receiver_id, expires_at DESC);
