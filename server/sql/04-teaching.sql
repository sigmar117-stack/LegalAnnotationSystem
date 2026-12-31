-- 账号仅用教学域。身份按班级保存，教师和学生不共享作答权限。
CREATE TABLE IF NOT EXISTS course_class (
  id VARCHAR(64) PRIMARY KEY, name VARCHAR(150) NOT NULL, class_code VARCHAR(16) NOT NULL UNIQUE,
  created_at DATETIME(6) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS course_member (
  class_id VARCHAR(64) NOT NULL, user_id VARCHAR(128) NOT NULL,
  role_code ENUM('TEACHER','STUDENT') NOT NULL, joined_at DATETIME(6) NOT NULL,
  PRIMARY KEY(class_id,user_id), KEY user_classes(user_id,class_id),
  FOREIGN KEY(class_id) REFERENCES course_class(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS exercise (
  id VARCHAR(64) PRIMARY KEY, class_id VARCHAR(64) NOT NULL, name VARCHAR(200) NOT NULL,
  deadline DATETIME(6) NOT NULL, auto_publish BOOLEAN NOT NULL, published_at DATETIME(6),
  closed_at DATETIME(6), revision INT NOT NULL, created_at DATETIME(6) NOT NULL,
  FOREIGN KEY(class_id) REFERENCES course_class(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

-- 移除篇目只停用，重新选回同一修订保留历史作答。公布时固定答案版本。
CREATE TABLE IF NOT EXISTS exercise_item (
  id VARCHAR(64) PRIMARY KEY, exercise_id VARCHAR(64) NOT NULL, revision_id VARCHAR(128) NOT NULL,
  active BOOLEAN NOT NULL, answer_id VARCHAR(64), UNIQUE(exercise_id,revision_id),
  KEY exercise_revision(revision_id), FOREIGN KEY(exercise_id) REFERENCES exercise(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS teaching_draft (
  class_id VARCHAR(64) NOT NULL, user_id VARCHAR(128) NOT NULL, kind ENUM('answer','exercise','retry') NOT NULL,
  work_id VARCHAR(128) NOT NULL, draft_rev BIGINT NOT NULL, snapshot JSON NOT NULL, layout JSON NOT NULL,
  PRIMARY KEY(class_id,user_id,kind,work_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS teaching_submission (
  id VARCHAR(64) PRIMARY KEY, class_id VARCHAR(64) NOT NULL, user_id VARCHAR(128) NOT NULL,
  kind ENUM('answer','exercise','retry') NOT NULL, work_id VARCHAR(128) NOT NULL,
  attempt_no INT NOT NULL, draft_rev BIGINT NOT NULL, snapshot JSON NOT NULL, submitted_at DATETIME(6) NOT NULL,
  UNIQUE(class_id,user_id,kind,work_id,attempt_no), KEY latest_answer(class_id,kind,work_id,attempt_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS teaching_receipt (
  class_id VARCHAR(64) NOT NULL, user_id VARCHAR(128) NOT NULL, request_id VARCHAR(128) NOT NULL,
  fingerprint CHAR(64) NOT NULL, response JSON NOT NULL,
  PRIMARY KEY(class_id,user_id,request_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

-- 由账号管理员授权首次建班。既有班级教师可继续建班。
CREATE TABLE IF NOT EXISTS teaching_creator (
  user_id VARCHAR(128) PRIMARY KEY
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
