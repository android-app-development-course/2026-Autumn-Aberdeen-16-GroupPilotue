-- Extend the kind constraint while preserving every previous draft and vote link.
CREATE TABLE ai_jobs_next (
  id TEXT PRIMARY KEY, fileId TEXT NOT NULL REFERENCES files,
  requesterId TEXT NOT NULL REFERENCES users,
  kind TEXT NOT NULL CHECK(kind IN ('requirements','plan','transcribe','assessment')),
  status TEXT NOT NULL CHECK(status IN ('queued','running','completed','failed')),
  source TEXT NOT NULL, baseVersion INTEGER, parentId TEXT REFERENCES ai_jobs_next,
  model TEXT NOT NULL, result TEXT, error TEXT, proposalId TEXT UNIQUE REFERENCES proposals,
  createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, itemId TEXT REFERENCES items,
  appliedAt INTEGER, step INTEGER NOT NULL DEFAULT 0, segments INTEGER NOT NULL DEFAULT 0
) STRICT;
INSERT INTO ai_jobs_next(id,fileId,requesterId,kind,status,source,baseVersion,parentId,model,result,error,proposalId,createdAt,updatedAt)
  SELECT id,fileId,requesterId,kind,status,source,baseVersion,parentId,model,result,error,proposalId,createdAt,updatedAt FROM ai_jobs;
DROP TABLE ai_jobs;
ALTER TABLE ai_jobs_next RENAME TO ai_jobs;
CREATE INDEX ai_history ON ai_jobs(fileId,kind,status,createdAt);
CREATE UNIQUE INDEX ai_active ON ai_jobs(fileId) WHERE status IN ('queued','running');
CREATE INDEX ai_assessment ON ai_jobs(fileId,itemId,requesterId,status);
