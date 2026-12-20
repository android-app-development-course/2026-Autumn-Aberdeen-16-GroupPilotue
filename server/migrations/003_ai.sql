-- Keep model output separate from official plans and settlement.
CREATE TABLE ai_jobs (
  id TEXT PRIMARY KEY, fileId TEXT NOT NULL REFERENCES files,
  requesterId TEXT NOT NULL REFERENCES users,
  kind TEXT NOT NULL CHECK(kind IN ('requirements','plan')),
  status TEXT NOT NULL CHECK(status IN ('queued','running','completed','failed')),
  source TEXT NOT NULL, baseVersion INTEGER, parentId TEXT REFERENCES ai_jobs,
  model TEXT NOT NULL, result TEXT, error TEXT, proposalId TEXT UNIQUE REFERENCES proposals,
  createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL
) STRICT;
CREATE INDEX ai_history ON ai_jobs(fileId,kind,status,createdAt);
CREATE UNIQUE INDEX ai_active ON ai_jobs(fileId) WHERE status IN ('queued','running');
