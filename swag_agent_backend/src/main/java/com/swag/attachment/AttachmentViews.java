package com.swag.attachment;

import java.util.List;

/**
 * 附件 REST / 提示词组装使用的视图对象。
 */
public final class AttachmentViews {

    private AttachmentViews() {
    }

    /** 上传成功后返回给前端的附件信息，id 用于随聊天请求回传。 */
    public record AttachmentView(Long id, String name, long sizeBytes, int charCount, boolean truncated) {
    }

    /** 单个文件失败原因；批量上传不会因为一个坏文件而放弃其它文件。 */
    public record UploadFailure(String name, String message) {
    }

    /** 批量上传结果；失败项放在 failures 里，成功项放在 attachments 里。 */
    public record UploadResult(List<AttachmentView> attachments, List<UploadFailure> failures) {
    }

    /** 注入系统提示词的一段附件正文。 */
    public record PromptAttachment(String name, String content, int charCount, boolean truncated) {
    }
}
