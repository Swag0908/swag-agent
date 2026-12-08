package com.swag.attachment;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 聊天附件配置。
 * <p>
 * 附件只支持“可读的文本类文件”（源码、Markdown、日志、JSON/CSV 等），
 * 读取后把正文存进 MySQL 的 {@code chat_attachment} 表，聊天时按附件 id 注入提示词。
 * 所有上限都在这里集中配置，避免前端和服务端各写一套魔法数字。
 */
@Component
@ConfigurationProperties(prefix = "app.attachments")
public class AttachmentProperties {

    /** 一次上传允许的文件数量。 */
    private int maxFilesPerRequest = 20;

    /** 单个文件原始字节上限（默认 10 MiB）。 */
    private long maxFileBytes = 10L * 1024 * 1024;

    /** 单个文件注入正文的字符上限；超出部分截断并标记。 */
    private int maxCharsPerFile = 40_000;

    /** 一次上传/一轮对话可注入的附件正文总字符上限。 */
    private int maxTotalChars = 100_000;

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

    public int getMaxCharsPerFile() {
        return maxCharsPerFile;
    }

    public void setMaxCharsPerFile(int maxCharsPerFile) {
        this.maxCharsPerFile = maxCharsPerFile;
    }

    public int getMaxTotalChars() {
        return maxTotalChars;
    }

    public void setMaxTotalChars(int maxTotalChars) {
        this.maxTotalChars = maxTotalChars;
    }

    public int getTtlHours() {
        return ttlHours;
    }

    public void setTtlHours(int ttlHours) {
        this.ttlHours = ttlHours;
    }
}
