CREATE TABLE users (
  id TEXT PRIMARY KEY, account TEXT NOT NULL UNIQUE COLLATE NOCASE, passwordHash TEXT NOT NULL,
  displayName TEXT NOT NULL, phone TEXT NOT NULL DEFAULT '', email TEXT NOT NULL DEFAULT '',
  avatar TEXT, skills TEXT NOT NULL DEFAULT '', availability TEXT NOT NULL DEFAULT '',
  reminderHours INTEGER NOT NULL DEFAULT 24, createdAt INTEGER NOT NULL
) STRICT;
CREATE TABLE sessions (
  digest TEXT PRIMARY KEY, userId TEXT NOT NULL REFERENCES users, expiresAt INTEGER NOT NULL
) STRICT;
CREATE INDEX session_owner ON sessions(userId);
CREATE TABLE courses (
  id TEXT PRIMARY KEY, ownerId TEXT NOT NULL REFERENCES users, code TEXT NOT NULL,
  name TEXT NOT NULL, term TEXT NOT NULL, UNIQUE(ownerId,code,term)
) STRICT;
CREATE TABLE projects (
  id TEXT PRIMARY KEY, courseId TEXT NOT NULL REFERENCES courses, ownerId TEXT NOT NULL REFERENCES users,
  name TEXT NOT NULL, groupName TEXT NOT NULL, totalPoints INTEGER NOT NULL CHECK(totalPoints>0),
  requireApproval INTEGER NOT NULL, archived INTEGER NOT NULL DEFAULT 0,
  planVersion INTEGER NOT NULL DEFAULT 0, createdAt INTEGER NOT NULL
) STRICT;
CREATE TABLE members (
  projectId TEXT NOT NULL REFERENCES projects, userId TEXT NOT NULL REFERENCES users,
  role TEXT NOT NULL CHECK(role IN ('owner','admin','member')), joinedAt INTEGER NOT NULL, leftAt INTEGER,
  PRIMARY KEY(projectId,userId)
) STRICT;
CREATE INDEX member_projects ON members(userId,leftAt);
CREATE TABLE invitations (
  id TEXT PRIMARY KEY, projectId TEXT NOT NULL REFERENCES projects, inviterId TEXT NOT NULL REFERENCES users,
  targetId TEXT REFERENCES users, code TEXT NOT NULL UNIQUE, expiresAt INTEGER NOT NULL,
  maxUses INTEGER NOT NULL, uses INTEGER NOT NULL DEFAULT 0, revoked INTEGER NOT NULL DEFAULT 0
) STRICT;
CREATE TABLE joins (
  id TEXT PRIMARY KEY, projectId TEXT NOT NULL REFERENCES projects, userId TEXT NOT NULL REFERENCES users,
  inviteId TEXT NOT NULL REFERENCES invitations, status TEXT NOT NULL, createdAt INTEGER NOT NULL
) STRICT;
CREATE UNIQUE INDEX pending_join ON joins(projectId,userId) WHERE status='pending';
CREATE TABLE items (
  id TEXT PRIMARY KEY, projectId TEXT NOT NULL REFERENCES projects, no INTEGER NOT NULL,
  title TEXT NOT NULL, description TEXT NOT NULL, ownerId TEXT NOT NULL REFERENCES users,
  points INTEGER NOT NULL CHECK(points>0), criteria TEXT NOT NULL, dueAt INTEGER,
  delivery TEXT NOT NULL, location TEXT NOT NULL, stage TEXT NOT NULL
    CHECK(stage IN ('todo','doing','pending','done','split','deleted')),
  accepted INTEGER CHECK(accepted BETWEEN 0 AND 100), parentId TEXT REFERENCES items,
  version INTEGER NOT NULL DEFAULT 1, updatedAt INTEGER NOT NULL, UNIQUE(projectId,no)
) STRICT;
CREATE TABLE shares (
  itemId TEXT NOT NULL REFERENCES items, userId TEXT NOT NULL REFERENCES users,
  basisPoints INTEGER NOT NULL CHECK(basisPoints BETWEEN 1 AND 10000), PRIMARY KEY(itemId,userId)
) STRICT;
CREATE TABLE dependencies (
  itemId TEXT NOT NULL REFERENCES items, prerequisiteId TEXT NOT NULL REFERENCES items,
  PRIMARY KEY(itemId,prerequisiteId), CHECK(itemId<>prerequisiteId)
) STRICT;
CREATE TABLE plans (
  projectId TEXT NOT NULL REFERENCES projects, version INTEGER NOT NULL, actorId TEXT NOT NULL REFERENCES users,
  snapshot TEXT NOT NULL, createdAt INTEGER NOT NULL, PRIMARY KEY(projectId,version)
) STRICT;
CREATE TABLE files (
  id TEXT PRIMARY KEY, projectId TEXT NOT NULL REFERENCES projects, userId TEXT NOT NULL REFERENCES users,
  seriesId TEXT NOT NULL, version INTEGER NOT NULL, name TEXT NOT NULL, mime TEXT NOT NULL,
  size INTEGER NOT NULL, sha256 TEXT NOT NULL, createdAt INTEGER NOT NULL,
  UNIQUE(seriesId,version), UNIQUE(seriesId,sha256)
) STRICT;
CREATE INDEX files_project ON files(projectId,createdAt);
CREATE TABLE jobs (
  id TEXT PRIMARY KEY, fileId TEXT NOT NULL REFERENCES files, status TEXT NOT NULL,
  progress INTEGER NOT NULL, error TEXT, metadata TEXT, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL
) STRICT;
CREATE INDEX jobs_file ON jobs(fileId,createdAt);
CREATE UNIQUE INDEX current_job ON jobs(fileId) WHERE status IN ('queued','running');
CREATE TABLE evidence (
  id TEXT PRIMARY KEY, fileId TEXT NOT NULL REFERENCES files, jobId TEXT REFERENCES jobs,
  authorId TEXT REFERENCES users, locator TEXT NOT NULL, text TEXT NOT NULL, createdAt INTEGER NOT NULL
) STRICT;
CREATE INDEX evidence_file ON evidence(fileId);
CREATE TABLE submissions (
  id TEXT PRIMARY KEY, itemId TEXT NOT NULL REFERENCES items, submitterId TEXT NOT NULL REFERENCES users,
  fileId TEXT REFERENCES files, link TEXT, text TEXT, note TEXT NOT NULL, fingerprint TEXT NOT NULL,
  createdAt INTEGER NOT NULL, accepted INTEGER CHECK(accepted BETWEEN 0 AND 100),
  reviewerId TEXT REFERENCES users, reviewedAt INTEGER, reason TEXT, shareSnapshot TEXT,
  UNIQUE(itemId,fingerprint)
) STRICT;
CREATE UNIQUE INDEX pending_submission ON submissions(itemId) WHERE accepted IS NULL;
CREATE TABLE proposals (
  id TEXT PRIMARY KEY, projectId TEXT NOT NULL REFERENCES projects, itemId TEXT REFERENCES items,
  kind TEXT NOT NULL CHECK(kind IN ('plan','correction','dispute','offline')),
  authorId TEXT NOT NULL REFERENCES users, reason TEXT NOT NULL, fileId TEXT REFERENCES files,
  before TEXT NOT NULL, changes TEXT NOT NULL, baseVersion INTEGER NOT NULL,
  status TEXT NOT NULL DEFAULT 'pending', createdAt INTEGER NOT NULL, closedAt INTEGER
) STRICT;
CREATE UNIQUE INDEX item_case ON proposals(itemId) WHERE status='pending' AND kind<>'plan';
CREATE UNIQUE INDEX active_plan ON proposals(projectId) WHERE status='pending' AND kind='plan';
CREATE TABLE votes (
  proposalId TEXT NOT NULL REFERENCES proposals, userId TEXT NOT NULL REFERENCES users,
  decision TEXT, decidedAt INTEGER, PRIMARY KEY(proposalId,userId)
) STRICT;
CREATE TABLE notifications (
  id TEXT PRIMARY KEY, userId TEXT NOT NULL REFERENCES users, projectId TEXT NOT NULL REFERENCES projects,
  kind TEXT NOT NULL, subjectId TEXT NOT NULL, message TEXT NOT NULL, createdAt INTEGER NOT NULL, readAt INTEGER,
  dedupKey TEXT UNIQUE
) STRICT;
CREATE INDEX notices_user ON notifications(userId,createdAt);
CREATE TABLE audit (
  sequence INTEGER PRIMARY KEY, projectId TEXT NOT NULL REFERENCES projects,
  actorId TEXT NOT NULL REFERENCES users, action TEXT NOT NULL, subjectId TEXT NOT NULL,
  details TEXT NOT NULL, createdAt INTEGER NOT NULL
) STRICT;
CREATE INDEX project_audit ON audit(projectId,sequence);
