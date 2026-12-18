-- Stage 1 formal tables. Internal IDs are UUID strings; platform references are logical IDs
-- until 01-platform.sql and 02-annotation.sql establish their physical types and foreign keys.
-- Configure the JDBC connection/session to UTC for DATETIME(6) timestamps.
CREATE TABLE IF NOT EXISTS formal_task (
    id VARCHAR(64) COLLATE utf8mb4_bin PRIMARY KEY,
    team_id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    name VARCHAR(200) NOT NULL,
    guide_version VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    deadline DATETIME(6) NOT NULL,
    stage ENUM('DRAFT','ANNOTATING','REVIEWING','OUTPUT') NOT NULL,
    created_by VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    created_at DATETIME(6) NOT NULL,
    INDEX ix_formal_task_team_stage (team_id, stage)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS formal_task_item (
    id VARCHAR(64) COLLATE utf8mb4_bin PRIMARY KEY,
    task_id VARCHAR(64) COLLATE utf8mb4_bin NOT NULL,
    revision_id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    deadline DATETIME(6) NULL,
    final_curator_id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    source_set_rev BIGINT UNSIGNED NOT NULL DEFAULT 0,
    finalized BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT uq_formal_task_item_revision UNIQUE (task_id, revision_id),
    CONSTRAINT fk_formal_item_task FOREIGN KEY (task_id) REFERENCES formal_task(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS formal_task_curator (
    task_id VARCHAR(64) COLLATE utf8mb4_bin NOT NULL,
    user_id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    PRIMARY KEY (task_id, user_id),
    CONSTRAINT fk_formal_curator_task FOREIGN KEY (task_id) REFERENCES formal_task(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS formal_assignment (
    id VARCHAR(64) COLLATE utf8mb4_bin PRIMARY KEY,
    task_item_id VARCHAR(64) COLLATE utf8mb4_bin NOT NULL,
    user_id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    deadline DATETIME(6) NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    progress ENUM('NOT_STARTED','IN_PROGRESS','SUBMITTED') NOT NULL DEFAULT 'NOT_STARTED',
    replaces_assignment_id VARCHAR(64) COLLATE utf8mb4_bin NULL,
    active_user_id VARCHAR(128) COLLATE utf8mb4_bin GENERATED ALWAYS AS (IF(active, user_id, NULL)) STORED,
    CONSTRAINT uq_formal_active_assignment UNIQUE (task_item_id, active_user_id),
    CONSTRAINT fk_formal_assignment_item FOREIGN KEY (task_item_id) REFERENCES formal_task_item(id),
    CONSTRAINT fk_formal_assignment_predecessor FOREIGN KEY (replaces_assignment_id) REFERENCES formal_assignment(id),
    INDEX ix_formal_assignment_user (user_id, active)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS formal_task_request (
    team_id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    actor_id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    operation VARCHAR(16) COLLATE utf8mb4_bin NOT NULL,
    request_id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    fingerprint CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    response_json JSON NULL,
    PRIMARY KEY (team_id, actor_id, operation, request_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

-- Stage 2. JSON payloads preserve the versioned snapshot/receipt; indexed columns
-- enforce ownership, uniqueness and optimistic revision checks.
CREATE TABLE IF NOT EXISTS formal_draft (
    assignment_id VARCHAR(64) PRIMARY KEY,
    rev BIGINT UNSIGNED NOT NULL,
    payload JSON NOT NULL,
    CONSTRAINT fk_formal_draft_assignment FOREIGN KEY (assignment_id) REFERENCES formal_assignment(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS formal_review_round (
    id VARCHAR(64) PRIMARY KEY,
    task_item_id VARCHAR(64) NOT NULL,
    phase ENUM('CUT','ELEMENT') NOT NULL,
    round_no INT UNSIGNED NOT NULL,
    source_rev BIGINT UNSIGNED NOT NULL,
    status ENUM('OPEN','PASSED','RETURNED') NOT NULL,
    payload JSON NOT NULL,
    UNIQUE KEY uq_formal_round (task_item_id, phase, round_no),
    CONSTRAINT fk_formal_round_item FOREIGN KEY (task_item_id) REFERENCES formal_task_item(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS formal_phase_submission (
    id VARCHAR(64) PRIMARY KEY,
    round_id VARCHAR(64) NOT NULL,
    assignment_id VARCHAR(64) NOT NULL,
    payload JSON NOT NULL,
    UNIQUE KEY uq_formal_phase_submission (round_id, assignment_id),
    CONSTRAINT fk_formal_phase_round FOREIGN KEY (round_id) REFERENCES formal_review_round(id),
    CONSTRAINT fk_formal_phase_assignment FOREIGN KEY (assignment_id) REFERENCES formal_assignment(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS formal_submission (
    id VARCHAR(64) PRIMARY KEY,
    assignment_id VARCHAR(64) NOT NULL,
    element_rev VARCHAR(64) NOT NULL,
    payload JSON NOT NULL,
    UNIQUE KEY uq_formal_submission_assignment (assignment_id),
    CONSTRAINT fk_formal_submission_assignment FOREIGN KEY (assignment_id) REFERENCES formal_assignment(id),
    CONSTRAINT fk_formal_submission_element FOREIGN KEY (element_rev) REFERENCES formal_review_round(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS formal_workspace_request (
    team_id VARCHAR(128) NOT NULL,
    actor_id VARCHAR(128) NOT NULL,
    operation VARCHAR(24) NOT NULL,
    request_id VARCHAR(128) NOT NULL,
    fingerprint CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    payload JSON NULL,
    PRIMARY KEY (team_id, actor_id, operation, request_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

-- Stage 3. Draft revisions keep the snapshot and its per-entry source mappings
-- together. A final record points to exactly one immutable draft revision.
CREATE TABLE IF NOT EXISTS formal_review_draft (
    task_item_id VARCHAR(64) NOT NULL,
    rev BIGINT UNSIGNED NOT NULL,
    source_set_rev BIGINT UNSIGNED NOT NULL,
    payload JSON NOT NULL,
    PRIMARY KEY (task_item_id, rev),
    UNIQUE KEY uq_formal_review_version (task_item_id, rev, source_set_rev),
    CONSTRAINT fk_formal_review_item FOREIGN KEY (task_item_id) REFERENCES formal_task_item(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS formal_dispute (
    id VARCHAR(64) PRIMARY KEY,
    task_item_id VARCHAR(64) NOT NULL,
    source_set_rev BIGINT UNSIGNED NOT NULL,
    status ENUM('OPEN','RESOLVED') NOT NULL,
    payload JSON NOT NULL,
    INDEX ix_formal_dispute_item (task_item_id, status),
    CONSTRAINT fk_formal_dispute_item FOREIGN KEY (task_item_id) REFERENCES formal_task_item(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS formal_final (
    id VARCHAR(64) PRIMARY KEY,
    task_item_id VARCHAR(64) NOT NULL,
    review_rev BIGINT UNSIGNED NOT NULL,
    source_set_rev BIGINT UNSIGNED NOT NULL,
    payload JSON NOT NULL,
    UNIQUE KEY uq_formal_final_item (task_item_id),
    CONSTRAINT fk_formal_final_draft FOREIGN KEY (task_item_id, review_rev, source_set_rev)
        REFERENCES formal_review_draft(task_item_id, rev, source_set_rev)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS formal_review_request (
    team_id VARCHAR(128) NOT NULL,
    actor_id VARCHAR(128) NOT NULL,
    operation VARCHAR(24) NOT NULL,
    request_id VARCHAR(128) NOT NULL,
    fingerprint CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    payload JSON NULL,
    PRIMARY KEY (team_id, actor_id, operation, request_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

-- Stage 4. Reserve a request and its frozen final-version inputs together.
-- The completed archive and status are updated in the same transaction.
CREATE TABLE IF NOT EXISTS formal_export (
    id VARCHAR(64) PRIMARY KEY,
    team_id VARCHAR(128) NOT NULL,
    actor_id VARCHAR(128) NOT NULL,
    request_id VARCHAR(128) NOT NULL,
    fingerprint CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_at DATETIME(6) NOT NULL,
    status ENUM('PENDING','GENERATING','COMPLETED','FAILED','CANCELLED') NOT NULL,
    payload JSON NULL,
    artifact LONGBLOB NULL,
    UNIQUE KEY uq_formal_export_request (team_id, actor_id, request_id),
    INDEX ix_formal_export_team_created (team_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

-- Auditable task-level curator handoff. Finalized item ownership and frozen records are preserved.
CREATE TABLE IF NOT EXISTS formal_curator_handoff (
    id VARCHAR(64) PRIMARY KEY,
    task_id VARCHAR(64) NOT NULL,
    from_user_id VARCHAR(128) NOT NULL,
    to_user_id VARCHAR(128) NOT NULL,
    affected_items_json JSON NOT NULL,
    actor_id VARCHAR(128) NOT NULL,
    reason TEXT NOT NULL,
    handed_off_at DATETIME(6) NOT NULL,
    INDEX ix_formal_handoff_task (task_id, handed_off_at),
    CONSTRAINT fk_formal_handoff_task FOREIGN KEY (task_id) REFERENCES formal_task(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
