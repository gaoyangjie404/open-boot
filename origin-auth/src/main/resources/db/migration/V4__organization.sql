ALTER TABLE sys_user ADD COLUMN department_code VARCHAR(24) NOT NULL DEFAULT '';
ALTER TABLE sys_user ADD COLUMN job_code VARCHAR(24) NOT NULL DEFAULT '';
CREATE INDEX idx_user_dept ON sys_user(tenant_id, department_code, deleted);
CREATE INDEX idx_user_job ON sys_user(tenant_id, job_code, deleted);

CREATE TABLE sys_role (
    tenant_id VARCHAR(40) NOT NULL,
    code VARCHAR(24) NOT NULL,
    name VARCHAR(60) NOT NULL,
    sort_order INT NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    remark VARCHAR(300) NOT NULL DEFAULT '',
    revision INT NOT NULL DEFAULT 0,
    data_scope VARCHAR(16) NOT NULL DEFAULT 'ALL',
    PRIMARY KEY (tenant_id, code)
) DEFAULT CHARSET=utf8mb4;

CREATE TABLE sys_department (
    tenant_id VARCHAR(40) NOT NULL,
    code VARCHAR(24) NOT NULL,
    name VARCHAR(60) NOT NULL,
    sort_order INT NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    remark VARCHAR(300) NOT NULL DEFAULT '',
    revision INT NOT NULL DEFAULT 0,
    parent_code VARCHAR(24) NOT NULL DEFAULT '',
    leader_id BIGINT,
    PRIMARY KEY (tenant_id, code)
) DEFAULT CHARSET=utf8mb4;

CREATE TABLE sys_job (
    tenant_id VARCHAR(40) NOT NULL,
    code VARCHAR(24) NOT NULL,
    name VARCHAR(60) NOT NULL,
    sort_order INT NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    remark VARCHAR(300) NOT NULL DEFAULT '',
    revision INT NOT NULL DEFAULT 0,
    PRIMARY KEY (tenant_id, code)
) DEFAULT CHARSET=utf8mb4;

CREATE TABLE sys_menu (
    tenant_id VARCHAR(40) NOT NULL,
    code VARCHAR(24) NOT NULL,
    name VARCHAR(60) NOT NULL,
    sort_order INT NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    remark VARCHAR(300) NOT NULL DEFAULT '',
    revision INT NOT NULL DEFAULT 0,
    group_name VARCHAR(40) NOT NULL,
    builtin BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (tenant_id, code)
) DEFAULT CHARSET=utf8mb4;

CREATE TABLE sys_role_menu (
    tenant_id VARCHAR(40) NOT NULL,
    role_code VARCHAR(24) NOT NULL,
    menu_code VARCHAR(24) NOT NULL,
    can_write BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (tenant_id, role_code, menu_code),
    FOREIGN KEY (tenant_id, role_code) REFERENCES sys_role(tenant_id, code),
    FOREIGN KEY (tenant_id, menu_code) REFERENCES sys_menu(tenant_id, code)
) DEFAULT CHARSET=utf8mb4;

CREATE TABLE sys_menu_template (
    code VARCHAR(24) PRIMARY KEY,
    name VARCHAR(60) NOT NULL,
    group_name VARCHAR(40) NOT NULL,
    sort_order INT NOT NULL
) DEFAULT CHARSET=utf8mb4;

INSERT INTO sys_menu_template (code, name, group_name, sort_order) VALUES
    ('dashboard', '数据看板', '首页', 10),
    ('users', '用户管理', '系统管理', 20),
    ('roles', '角色管理', '系统管理', 30),
    ('menus', '菜单管理', '系统管理', 40),
    ('departments', '部门管理', '系统管理', 50),
    ('jobs', '岗位管理', '系统管理', 60),
    ('dictionary', '数据字典', '系统管理', 70),
    ('settings', '参数配置', '系统管理', 80),
    ('notices', '通知公告', '系统管理', 90),
    ('tenant', '当前租户', '租户管理', 100),
    ('tenants', '租户列表', '租户管理', 110),
    ('plans', '租户套餐', '租户管理', 120),
    ('files', '文件管理', '资源管理', 130),
    ('storage', '存储配置', '资源管理', 140),
    ('messages', '消息中心', '资源管理', 150),
    ('session', '当前会话', '系统监控', 160),
    ('online', '在线用户', '系统监控', 170),
    ('tasks', '定时任务', '系统监控', 180),
    ('services', '服务监控', '系统监控', 190),
    ('cache', '缓存监控', '系统监控', 200),
    ('logins', '登录日志', '日志审计', 210),
    ('operations', '操作日志', '日志审计', 220),
    ('apps', '应用管理', '开放平台', 230),
    ('grants', '接口授权', '开放平台', 240),
    ('usage', '调用统计', '开放平台', 250),
    ('api', '接口文档', '开发工具', 260),
    ('generator', '代码生成', '开发工具', 270);

INSERT INTO sys_menu (tenant_id, code, name, group_name, sort_order, builtin)
SELECT t.tenant_id, m.code, m.name, m.group_name, m.sort_order, TRUE
FROM sys_tenant t CROSS JOIN sys_menu_template m;
INSERT INTO sys_role (tenant_id, code, name, sort_order)
SELECT tenant_id, 'ADMIN', '管理员', 0 FROM sys_tenant;
INSERT INTO sys_role (tenant_id, code, name, sort_order)
SELECT tenant_id, 'MEMBER', '成员', 10 FROM sys_tenant;
