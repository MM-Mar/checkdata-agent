-- 业务化优化 分支1（员工工作台）2026-12-16
-- W5: sys_dept 加月度租赁目标列（业绩完成率基准；为空时按"上月同期×1.1"自动计算）
USE checkdata_agent;

ALTER TABLE sys_dept ADD COLUMN monthly_target_rentals INT NULL COMMENT '部门月度租赁目标(员工业绩完成率基准)' AFTER sort;
