-- Manual checklist entries are independent of review and settlement.
CREATE TABLE checkpoints (
  id TEXT PRIMARY KEY, itemId TEXT NOT NULL REFERENCES items,
  userId TEXT NOT NULL REFERENCES users, title TEXT NOT NULL, unit TEXT NOT NULL,
  target INTEGER NOT NULL CHECK(target>0), achieved INTEGER NOT NULL DEFAULT 0,
  version INTEGER NOT NULL DEFAULT 1, updatedAt INTEGER NOT NULL,
  CHECK(achieved>=0 AND achieved<=target)
) STRICT;
CREATE INDEX checkpoints_item ON checkpoints(itemId);
CREATE TABLE progress_events (
  id TEXT PRIMARY KEY, itemId TEXT NOT NULL REFERENCES items,
  authorId TEXT NOT NULL REFERENCES users, checkpointId TEXT REFERENCES checkpoints,
  achieved INTEGER, note TEXT NOT NULL, fileId TEXT REFERENCES files, createdAt INTEGER NOT NULL
) STRICT;
CREATE INDEX progress_item ON progress_events(itemId,createdAt);
CREATE INDEX pending_proposal ON proposals(projectId,status);
CREATE INDEX duplicate_submission ON submissions(fingerprint);
