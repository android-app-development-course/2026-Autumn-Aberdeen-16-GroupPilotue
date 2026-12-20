-- Delay prediction, project-level AI drafts, version comparison and traceable reports.
-- Existing plan, progress, settlement and ai_jobs contracts stay unchanged.
CREATE TABLE risks (
  id TEXT PRIMARY KEY,
  projectId TEXT NOT NULL REFERENCES projects,
  itemId TEXT NOT NULL REFERENCES items,
  planVersion INTEGER NOT NULL,
  severity TEXT NOT NULL CHECK(severity IN ('low','medium','high')),
  fingerprint TEXT NOT NULL,
  status TEXT NOT NULL DEFAULT 'open' CHECK(status IN ('open','resolved')),
  predictedFinishAt INTEGER,
  overdueDays REAL,
  slackHours REAL,
  paths TEXT NOT NULL,
  basis TEXT NOT NULL,
  createdAt INTEGER NOT NULL,
  updatedAt INTEGER NOT NULL,
  resolvedAt INTEGER,
  UNIQUE(projectId,itemId,fingerprint)
) STRICT;
CREATE INDEX risk_project ON risks(projectId,status,severity);
CREATE INDEX risk_item ON risks(itemId,createdAt);

CREATE TABLE ai_insights (
  id TEXT PRIMARY KEY,
  projectId TEXT NOT NULL REFERENCES projects,
  kind TEXT NOT NULL CHECK(kind IN ('risk_explain','adjust','compare','contribution')),
  requesterId TEXT NOT NULL REFERENCES users,
  status TEXT NOT NULL CHECK(status IN ('queued','running','completed','failed')),
  source TEXT NOT NULL,
  baseVersion INTEGER,
  fileId TEXT REFERENCES files,
  previousFileId TEXT REFERENCES files,
  itemId TEXT REFERENCES items,
  model TEXT NOT NULL,
  result TEXT,
  error TEXT,
  proposalId TEXT UNIQUE REFERENCES proposals,
  createdAt INTEGER NOT NULL,
  updatedAt INTEGER NOT NULL
) STRICT;
CREATE INDEX insight_history ON ai_insights(projectId,kind,status,createdAt);
CREATE INDEX insight_file ON ai_insights(fileId,previousFileId,kind,status);
CREATE UNIQUE INDEX insight_active ON ai_insights(projectId,kind) WHERE status IN ('queued','running');

-- Immutable snapshots of a contribution report. Calculations are always server-side.
CREATE TABLE reports (
  id TEXT PRIMARY KEY,
  projectId TEXT NOT NULL REFERENCES projects,
  requesterId TEXT NOT NULL REFERENCES users,
  planVersion INTEGER NOT NULL,
  digest TEXT NOT NULL,
  data TEXT NOT NULL,
  createdAt INTEGER NOT NULL
) STRICT;
CREATE INDEX report_project ON reports(projectId,createdAt);
