-- 内置 v1.2 不依赖表记录。自定义版本仅对发布团体可见。
CREATE TABLE IF NOT EXISTS annotation_guide (
  team_id VARCHAR(128) NOT NULL,
  version VARCHAR(128) NOT NULL,
  definition JSON NOT NULL,
  created_by VARCHAR(128) NOT NULL,
  created_at DATETIME(6) NOT NULL,
  PRIMARY KEY(team_id,version)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
