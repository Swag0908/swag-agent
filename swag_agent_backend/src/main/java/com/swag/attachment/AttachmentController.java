package com.swag.attachment;

import com.swag.auth.UserContextHolder;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * 聊天附件 REST：上传 / 删除。
 * <p>
 * 聊天时由 {@code GET /test/chat/stream/events?...&attachmentIds=1,2} 携带附件 id，
 * 正文不会出现在 URL 中。登录校验由 {@code AuthFilter} 统一完成。
 */
@RestController
@RequestMapping("/attachments")
public class AttachmentController {

    private final AttachmentService service;

    public AttachmentController(AttachmentService service) {
        this.service = service;
    }

    /**
     * 批量上传文本类文件。
     *
     * @param files         上传的文件；文件夹上传时前端按同一顺序传 relativePaths
     * @param relativePaths 保留文件夹层级（例如 {@code docs/api.md}），缺省时用原始文件名
     */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public AttachmentViews.UploadResult upload(
            @RequestParam("files") List<MultipartFile> files,
            @RequestParam(value = "relativePaths", required = false) List<String> relativePaths) {
        return service.upload(UserContextHolder.currentUserId(), files, relativePaths);
    }

    /** 删除尚未发送或不再需要的附件，避免占用存储。 */
    @DeleteMapping("/{id}")
    public void delete(@PathVariable Long id) {
        if (!service.delete(UserContextHolder.currentUserId(), id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "附件不存在");
        }
    }
}
