-- 仅用于已经建立过教学表、kind 尚无 retry 选项的数据库。
ALTER TABLE teaching_draft MODIFY kind ENUM('answer','exercise','retry') NOT NULL;
ALTER TABLE teaching_submission MODIFY kind ENUM('answer','exercise','retry') NOT NULL;
