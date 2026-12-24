CREATE TABLE sys_dict_type (
    tenant_id VARCHAR(40) NOT NULL,
    code VARCHAR(24) NOT NULL,
    name VARCHAR(60) NOT NULL,
    sort_order INT NOT NULL DEFAULT 0,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    remark VARCHAR(300) NOT NULL DEFAULT '',
    revision INT NOT NULL DEFAULT 0,
    PRIMARY KEY (tenant_id, code)
) DEFAULT CHARSET=utf8mb4;

CREATE TABLE sys_dict_item (
    tenant_id VARCHAR(40) NOT NULL,
    type_code VARCHAR(24) NOT NULL,
    code VARCHAR(24) NOT NULL,
    label VARCHAR(60) NOT NULL,
    dict_value VARCHAR(200) NOT NULL,
    sort_order INT NOT NULL DEFAULT 0,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    remark VARCHAR(300) NOT NULL DEFAULT '',
    PRIMARY KEY (tenant_id, type_code, code),
    FOREIGN KEY (tenant_id, type_code) REFERENCES sys_dict_type(tenant_id, code)
) DEFAULT CHARSET=utf8mb4;

CREATE TABLE sys_setting (
    tenant_id VARCHAR(40) NOT NULL,
    code VARCHAR(60) NOT NULL,
    name VARCHAR(120) NOT NULL,
    setting_value VARCHAR(1000) NOT NULL,
    setting_type VARCHAR(16) NOT NULL DEFAULT 'STRING',
    remark VARCHAR(300) NOT NULL DEFAULT '',
    revision INT NOT NULL DEFAULT 0,
    PRIMARY KEY (tenant_id, code)
) DEFAULT CHARSET=utf8mb4;

INSERT INTO sys_dict_type (tenant_id, code, name, sort_order) SELECT tenant_id, 'user_status', '用户状态', 10 FROM sys_tenant WHERE NOT EXISTS (SELECT 1 FROM sys_dict_type d WHERE d.tenant_id = sys_tenant.tenant_id AND d.code = 'user_status');
INSERT INTO sys_dict_item (tenant_id, type_code, code, label, dict_value, sort_order) SELECT tenant_id, 'user_status', 'enabled', '启用', 'ENABLED', 10 FROM sys_tenant WHERE NOT EXISTS (SELECT 1 FROM sys_dict_item i WHERE i.tenant_id = sys_tenant.tenant_id AND i.type_code = 'user_status' AND i.code = 'enabled');
INSERT INTO sys_dict_item (tenant_id, type_code, code, label, dict_value, sort_order) SELECT tenant_id, 'user_status', 'disabled', '停用', 'DISABLED', 20 FROM sys_tenant WHERE NOT EXISTS (SELECT 1 FROM sys_dict_item i WHERE i.tenant_id = sys_tenant.tenant_id AND i.type_code = 'user_status' AND i.code = 'disabled');

INSERT INTO sys_dict_type (tenant_id, code, name, sort_order) SELECT tenant_id, 'gender', '性别', 20 FROM sys_tenant WHERE NOT EXISTS (SELECT 1 FROM sys_dict_type d WHERE d.tenant_id = sys_tenant.tenant_id AND d.code = 'gender');
INSERT INTO sys_dict_item (tenant_id, type_code, code, label, dict_value, sort_order) SELECT tenant_id, 'gender', 'male', '男', 'MALE', 10 FROM sys_tenant WHERE NOT EXISTS (SELECT 1 FROM sys_dict_item i WHERE i.tenant_id = sys_tenant.tenant_id AND i.type_code = 'gender' AND i.code = 'male');
INSERT INTO sys_dict_item (tenant_id, type_code, code, label, dict_value, sort_order) SELECT tenant_id, 'gender', 'female', '女', 'FEMALE', 20 FROM sys_tenant WHERE NOT EXISTS (SELECT 1 FROM sys_dict_item i WHERE i.tenant_id = sys_tenant.tenant_id AND i.type_code = 'gender' AND i.code = 'female');

INSERT INTO sys_setting (tenant_id, code, name, setting_value, setting_type, remark) SELECT tenant_id, 'site.title', '站点标题', 'Origin 管理后台', 'STRING', '浏览器标签页显示名称' FROM sys_tenant WHERE NOT EXISTS (SELECT 1 FROM sys_setting s WHERE s.tenant_id = sys_tenant.tenant_id AND s.code = 'site.title');
INSERT INTO sys_setting (tenant_id, code, name, setting_value, setting_type, remark) SELECT tenant_id, 'login.lock.minutes', '登录锁定时长（分钟）', '30', 'NUMBER', '连续输错密码后锁定时长' FROM sys_tenant WHERE NOT EXISTS (SELECT 1 FROM sys_setting s WHERE s.tenant_id = sys_tenant.tenant_id AND s.code = 'login.lock.minutes');
INSERT INTO sys_setting (tenant_id, code, name, setting_value, setting_type, remark) SELECT tenant_id, 'upload.max.size.mb', '上传文件大小上限（MB）', '50', 'NUMBER', '单文件最大字节数' FROM sys_tenant WHERE NOT EXISTS (SELECT 1 FROM sys_setting s WHERE s.tenant_id = sys_tenant.tenant_id AND s.code = 'upload.max.size.mb');
INSERT INTO sys_setting (tenant_id, code, name, setting_value, setting_type, remark) SELECT tenant_id, 'session.timeout.minutes', '会话超时（分钟）', '120', 'NUMBER', '无操作自动退出时间' FROM sys_tenant WHERE NOT EXISTS (SELECT 1 FROM sys_setting s WHERE s.tenant_id = sys_tenant.tenant_id AND s.code = 'session.timeout.minutes');
INSERT INTO sys_setting (tenant_id, code, name, setting_value, setting_type, remark) SELECT tenant_id, 'notification.enabled', '是否启用通知', 'true', 'BOOLEAN', '关闭后站内通知不推送' FROM sys_tenant WHERE NOT EXISTS (SELECT 1 FROM sys_setting s WHERE s.tenant_id = sys_tenant.tenant_id AND s.code = 'notification.enabled');
