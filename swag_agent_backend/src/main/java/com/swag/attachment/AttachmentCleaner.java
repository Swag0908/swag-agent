package com.swag.attachment;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 每天凌晨清理超过保留时长的附件（默认 72 小时）。
 * 附件正文只用于发送时的那一轮对话；保留几天是为了容忍用户“上传后过一会儿再发”。
 */
@Component
public class AttachmentCleaner {

    private final AttachmentService service;

    public AttachmentCleaner(AttachmentService service) {
        this.service = service;
    }

    @Scheduled(cron = "0 20 4 * * *")
    public void purgeExpired() {
        service.purgeExpired();
    }
}
