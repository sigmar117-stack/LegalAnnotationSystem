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
