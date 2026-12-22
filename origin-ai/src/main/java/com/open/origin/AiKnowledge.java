package com.open.origin;

import com.baomidou.mybatisplus.annotation.TableName;

@TableName("ai_knowledge")
public class AiKnowledge {
    public Long id;
    public String tenantId;
    public String title;
    public String content;
    public boolean enabled = true;
    public boolean deleted;
    public int revision;
}
