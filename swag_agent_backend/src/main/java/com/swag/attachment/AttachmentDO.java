package com.swag.attachment;

import java.time.LocalDateTime;

/**
 * 一份已上传附件的数据库记录。
 *
 * @param name        展示用文件名（文件夹上传时保留相对路径，如 {@code docs/api.md}）
 * @param sizeBytes   原始文件字节数
 * @param charCount   原始文本字符数（截断前，供前端提示“已截断”）
 * @param truncated   入库正文是否因为上限被截断
 * @param content     实际注入模型的文本正文
 * @param createdAt   上传时间，用于过期清理
 */
public record AttachmentDO(
        Long id,
        Long userId,
        String name,
        long sizeBytes,
        int charCount,
        boolean truncated,
        String content,
        LocalDateTime createdAt) {
}
