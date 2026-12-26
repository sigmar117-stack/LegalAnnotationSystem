-- 01-platform.sql — 公共平台表：账号、会话、注册申请、团体、成员与身份、入团申请、文书、正文修订、操作日志
-- 执行顺序：01-platform.sql → 02-annotation.sql → 03-formal.sql → 04-teaching.sql
-- 约定：ID 均为不透明字符串（VARCHAR(128)）；DATETIME(6) 统一保存 UTC；字符集 utf8mb4，排序规则 utf8mb4_bin。
-- 01 不引用 02/03/04 的表：教学班级、指南版本等由对应编号脚本创建；班级文书以 org_type='CLASS' + org_id 标识，归属在业务层校验。

CREATE TABLE IF NOT EXISTS account (
    id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    domain ENUM('FORMAL','TEACHING') NOT NULL,
    name VARCHAR(100) NOT NULL,
    email VARCHAR(254) NOT NULL,
    phone VARCHAR(32) NULL,
    unit VARCHAR(200) NULL,
    password_hash VARCHAR(100) NULL,
    status ENUM('PENDING','ACTIVE','DISABLED') NOT NULL DEFAULT 'PENDING',
    failed_login_count INT UNSIGNED NOT NULL DEFAULT 0,
    locked_until DATETIME(6) NULL,
    activation_token_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    activation_expires_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_account_domain_email (domain, email),
    KEY ix_account_email (email)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

-- 会话按系统域分开：formal_session / teaching_session 两个 Cookie 各自对应一行。
-- token_hash 为随机会话令牌的 SHA-256（hex），不保存明文令牌。退出时删除对应行。
CREATE TABLE IF NOT EXISTS account_session (
    token_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    account_id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    domain ENUM('FORMAL','TEACHING') NOT NULL,
    created_at DATETIME(6) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    PRIMARY KEY (token_hash),
    KEY ix_account_session_account (account_id, domain),
    CONSTRAINT fk_account_session_account FOREIGN KEY (account_id) REFERENCES account(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

-- 注册申请：受理编号（receipt_no）对外返回；审核开通由开发维护方在系统外完成，记录结果与拒绝原因。
CREATE TABLE IF NOT EXISTS registration_request (
    id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    domain ENUM('FORMAL','TEACHING') NOT NULL DEFAULT 'FORMAL',
    receipt_no VARCHAR(64) COLLATE utf8mb4_bin NOT NULL,
    name VARCHAR(100) NOT NULL,
    email VARCHAR(254) NOT NULL,
    unit VARCHAR(200) NOT NULL,
    status ENUM('PENDING','APPROVED','REJECTED') NOT NULL DEFAULT 'PENDING',
    reject_reason VARCHAR(500) NULL,
    reviewed_by VARCHAR(128) COLLATE utf8mb4_bin NULL,
    reviewed_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_registration_receipt (receipt_no),
    KEY ix_registration_domain_email (domain, email)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

-- 团体行是成员权限的稳定锁对象：正式业务按 SHARED（FOR SHARE）加锁，成员/身份变更按 EXCLUSIVE（FOR UPDATE）加锁。
-- 解散只改 status 为 DISSOLVED，不物理删除，以保留历史结果与审计。
CREATE TABLE IF NOT EXISTS team (
    id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    name VARCHAR(200) NOT NULL,
    invite_code VARCHAR(32) COLLATE utf8mb4_bin NOT NULL,
    owner_id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    status ENUM('ACTIVE','DISSOLVED') NOT NULL DEFAULT 'ACTIVE',
    created_by VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    dissolved_at DATETIME(6) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_team_invite_code (invite_code),
    KEY ix_team_owner (owner_id),
    CONSTRAINT fk_team_owner FOREIGN KEY (owner_id) REFERENCES account(id),
    CONSTRAINT fk_team_creator FOREIGN KEY (created_by) REFERENCES account(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

-- 成员关系与业务身份分开：审核通过的成员可以没有任何业务身份（annotation/curator），但不能因此进入标注区或裁定区。
-- 移除成员将 active 置为 FALSE 并记录 removed_at，保留成员行以衔接历史署名与版本关联。
CREATE TABLE IF NOT EXISTS team_member (
    team_id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    account_id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    joined_at DATETIME(6) NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    removed_at DATETIME(6) NULL,
    PRIMARY KEY (team_id, account_id),
    KEY ix_team_member_account (account_id, active),
    CONSTRAINT fk_team_member_team FOREIGN KEY (team_id) REFERENCES team(id),
    CONSTRAINT fk_team_member_account FOREIGN KEY (account_id) REFERENCES account(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

-- 团内业务身份逐条记录（兼任身份为多行）：ADMIN 管理员、ANNOTATOR 标注员、CURATOR 裁定员。
-- 最高管理由 team.owner_id 表示，并同时视为拥有 ADMIN 权限；owner_id 全局唯一于该团体。
CREATE TABLE IF NOT EXISTS team_member_role (
    team_id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    account_id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    role ENUM('ADMIN','ANNOTATOR','CURATOR') NOT NULL,
    granted_by VARCHAR(128) COLLATE utf8mb4_bin NULL,
    granted_at DATETIME(6) NOT NULL,
    PRIMARY KEY (team_id, account_id, role),
    CONSTRAINT fk_team_role_member FOREIGN KEY (team_id, account_id)
        REFERENCES team_member(team_id, account_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS team_join_request (
    id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    team_id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    account_id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    note VARCHAR(500) NULL,
    status ENUM('PENDING','APPROVED','REJECTED') NOT NULL DEFAULT 'PENDING',
    reviewed_by VARCHAR(128) COLLATE utf8mb4_bin NULL,
    reviewed_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY ix_join_team_status (team_id, status),
    KEY ix_join_account (account_id, status),
    CONSTRAINT fk_join_team FOREIGN KEY (team_id) REFERENCES team(id),
    CONSTRAINT fk_join_account FOREIGN KEY (account_id) REFERENCES account(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

-- 文书同时服务团体（TEAM）与教学班级（CLASS）；02/04 脚本创建后只在业务层校验归属，不在此建跨脚本外键。
CREATE TABLE IF NOT EXISTS document (
    id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    org_type ENUM('TEAM','CLASS') NOT NULL,
    org_id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    title VARCHAR(300) NOT NULL,
    case_kind VARCHAR(32) NOT NULL,
    meta JSON NULL,
    status ENUM('ACTIVE','ARCHIVED') NOT NULL DEFAULT 'ACTIVE',
    created_by VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    archived_at DATETIME(6) NULL,
    PRIMARY KEY (id),
    KEY ix_document_org (org_type, org_id, status),
    KEY ix_document_title (org_type, org_id, title),
    CONSTRAINT fk_document_creator FOREIGN KEY (created_by) REFERENCES account(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

-- 正文修订不可变：正文或裁判理由范围变化时新增 revision 行，旧 revision 继续供在途任务与已发布练习读取。
-- reason_start/reason_end 为全文 UTF-16 码元下标，左闭右开；交换文件与导出使用 Unicode 码点，由交换模块换算。
CREATE TABLE IF NOT EXISTS document_revision (
    id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    document_id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    revision_no INT UNSIGNED NOT NULL,
    text LONGTEXT NOT NULL,
    reason_start INT UNSIGNED NOT NULL,
    reason_end INT UNSIGNED NOT NULL,
    confirmed BOOLEAN NOT NULL DEFAULT TRUE,
    created_by VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_revision_document_no (document_id, revision_no),
    CONSTRAINT fk_revision_document FOREIGN KEY (document_id) REFERENCES document(id),
    CONSTRAINT fk_revision_creator FOREIGN KEY (created_by) REFERENCES account(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

-- 业务操作日志：操作者、组织、对象、动作、时间、结果；不记录口令、完整作答或全文。
-- 成功事件须与对应业务写入处于同一事务。
CREATE TABLE IF NOT EXISTS audit_log (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    actor_id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    org_type ENUM('TEAM','CLASS','PLATFORM') NOT NULL,
    org_id VARCHAR(128) COLLATE utf8mb4_bin NULL,
    object_id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    action VARCHAR(64) COLLATE utf8mb4_bin NOT NULL,
    result VARCHAR(16) COLLATE utf8mb4_bin NOT NULL DEFAULT 'SUCCESS',
    at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY ix_audit_org_at (org_type, org_id, at),
    KEY ix_audit_actor_at (actor_id, at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
