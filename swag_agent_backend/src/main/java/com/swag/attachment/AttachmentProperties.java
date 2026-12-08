package com.swag.attachment;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 聊天附件配置。
 * <p>
 * 附件只支持“可读的文本类文件”（源码、Markdown、日志、JSON/CSV 等），
 * 读取后把正文存进 MySQL 的 {@code chat_attachment} 表，聊天时按附件 id 注入提示词。
 * 服务端的文件大小、数量和保留期限统一在这里配置。
 */
@Component
@ConfigurationProperties(prefix = "app.attachments")
public class AttachmentProperties {

    /** 一次上传允许的文件数量。 */
    private int maxFilesPerRequest = 20;

    /** 单个文件原始字节上限（默认 5 MiB）。 */
    private long maxFileBytes = 5L * 1024 * 1024;

    /** 附件保留时长（小时）；过期后由定时任务清理。 */
    private int ttlHours = 72;

    public int getMaxFilesPerRequest() {
        return maxFilesPerRequest;
    }

    public void setMaxFilesPerRequest(int maxFilesPerRequest) {
        this.maxFilesPerRequest = maxFilesPerRequest;
    }

    public long getMaxFileBytes() {
        return maxFileBytes;
    }

    public void setMaxFileBytes(long maxFileBytes) {
        this.maxFileBytes = maxFileBytes;
    }

    public int getTtlHours() {
        return ttlHours;
    }

    public void setTtlHours(int ttlHours) {
        this.ttlHours = ttlHours;
    }
}
