package com.swag.attachment;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 附件上传、按轮次注入与过期清理。
 * <p>
 * 上传时不把正文塞进聊天 query（GET SSE 的 URL 有长度限制），而是先落库拿到附件 id，
 * 聊天请求只回传少量 id；服务端在组装系统提示词时按 id 读出正文，作为“本轮附件”注入。
 */
@Service
public class AttachmentService {

    private static final Logger log = LoggerFactory.getLogger(AttachmentService.class);

    private final AttachmentRepository repository;
    private final AttachmentProperties properties;

    public AttachmentService(AttachmentRepository repository, AttachmentProperties properties) {
        this.repository = repository;
        this.properties = properties;
    }

    /**
     * 批量上传。一个文件失败不影响其它文件，失败原因放进 failures 返回给前端。
     */
    public AttachmentViews.UploadResult upload(Long userId, List<MultipartFile> files,
                                               List<String> relativePaths) {
        requireUser(userId);
        if (files == null || files.isEmpty()) {
            throw badRequest("请选择要上传的文件");
        }
        if (files.size() > properties.getMaxFilesPerRequest()) {
            throw badRequest("一次最多上传 " + properties.getMaxFilesPerRequest() + " 个文件");
        }

        List<AttachmentViews.AttachmentView> attachments = new ArrayList<>();
        List<AttachmentViews.UploadFailure> failures = new ArrayList<>();
        int usedChars = 0;

        for (int i = 0; i < files.size(); i++) {
            MultipartFile file = files.get(i);
            String rawName = pickName(file, relativePaths, i);
            String name;
            try {
                name = AttachmentTextExtractor.sanitizeDisplayName(rawName);
            }
            catch (IllegalArgumentException e) {
                failures.add(new AttachmentViews.UploadFailure(rawName, e.getMessage()));
                continue;
            }
            if (file == null || file.isEmpty()) {
                failures.add(new AttachmentViews.UploadFailure(name, "文件为空"));
                continue;
            }
            if (file.getSize() > properties.getMaxFileBytes()) {
                failures.add(new AttachmentViews.UploadFailure(name,
                        "文件超过 " + megabytes(properties.getMaxFileBytes()) + "MB 上限"));
                continue;
            }
            int remaining = properties.getMaxTotalChars() - usedChars;
            if (remaining <= 0) {
                failures.add(new AttachmentViews.UploadFailure(name,
                        "本次上传的附件总字数已达到 " + properties.getMaxTotalChars() + " 字符上限"));
                continue;
            }

            try {
                byte[] bytes = file.getBytes();
                int maxChars = Math.min(properties.getMaxCharsPerFile(), remaining);
                AttachmentTextExtractor.Extraction extraction =
                        AttachmentTextExtractor.extract(name, bytes, maxChars);
                if (!extraction.ok()) {
                    failures.add(new AttachmentViews.UploadFailure(name, extraction.error()));
                    continue;
                }
                LocalDateTime now = LocalDateTime.now();
                AttachmentDO saved = repository.insert(userId, name, bytes.length, extraction.content(),
                        extraction.charCount(), extraction.truncated(), now);
                usedChars += extraction.content().length();
                attachments.add(new AttachmentViews.AttachmentView(saved.id(), saved.name(),
                        saved.sizeBytes(), saved.charCount(), saved.truncated()));
            }
            catch (IOException e) {
                failures.add(new AttachmentViews.UploadFailure(name, "读取文件失败：" + e.getMessage()));
            }
        }
        return new AttachmentViews.UploadResult(attachments, failures);
    }

    /**
     * 按聊天请求里的附件 id 读取正文；不属于当前用户或已过期的 id 明确报错，避免静默丢附件。
     * 同一轮的总字符预算在这里再兜一次，防止跨多次上传拼出超长上下文。
     */
    public List<AttachmentViews.PromptAttachment> resolveForPrompt(Long userId, List<Long> requestedIds) {
        requireUser(userId);
        List<Long> ids = requestedIds == null ? List.of() : new ArrayList<>(new LinkedHashSet<>(requestedIds));
        if (ids.isEmpty()) {
            return List.of();
        }
        if (ids.size() > properties.getMaxFilesPerRequest()) {
            throw badRequest("一次最多携带 " + properties.getMaxFilesPerRequest() + " 个附件");
        }

        List<AttachmentDO> rows = repository.findByIds(userId, ids);
        Map<Long, AttachmentDO> byId = rows.stream()
                .collect(Collectors.toMap(AttachmentDO::id, Function.identity(), (a, b) -> a));
        List<Long> missing = ids.stream().filter(id -> !byId.containsKey(id)).toList();
        if (!missing.isEmpty()) {
            throw badRequest("附件不存在或已过期，请重新上传：" + missing);
        }

        List<AttachmentViews.PromptAttachment> parts = new ArrayList<>();
        int usedChars = 0;
        for (Long id : ids) {
            AttachmentDO row = byId.get(id);
            int remaining = properties.getMaxTotalChars() - usedChars;
            String content = row.content();
            boolean truncated = row.truncated();
            if (content.length() > remaining) {
                content = safePrefix(content, Math.max(0, remaining));
                truncated = true;
            }
            usedChars += content.length();
            parts.add(new AttachmentViews.PromptAttachment(row.name(), content, row.charCount(), truncated));
        }
        return parts;
    }

    /** 删除当前用户自己的附件；不存在时返回 false（由控制器转 404）。 */
    public boolean delete(Long userId, Long id) {
        requireUser(userId);
        return repository.deleteOwned(id, userId) > 0;
    }

    /** 定时清理过期附件。 */
    public int purgeExpired() {
        int deleted = repository.deleteOlderThan(LocalDateTime.now().minusHours(properties.getTtlHours()));
        if (deleted > 0) {
            log.info("已清理过期聊天附件 {} 个", deleted);
        }
        return deleted;
    }

    private String pickName(MultipartFile file, List<String> relativePaths, int index) {
        String relative = relativePaths != null && index < relativePaths.size()
                ? relativePaths.get(index) : null;
        if (relative != null && !relative.isBlank()) {
            return relative;
        }
        return file == null ? "" : Objects.toString(file.getOriginalFilename(), "");
    }

    private void requireUser(Long userId) {
        if (userId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "请先登录");
        }
    }

    private ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private long megabytes(long bytes) {
        return bytes / (1024L * 1024L);
    }

    /** 按 UTF-16 长度截断，避免把 emoji 的代理对切成半个字符。 */
    private static String safePrefix(String text, int maxChars) {
        int cut = Math.min(maxChars, text.length());
        if (cut > 0 && cut < text.length()
                && Character.isHighSurrogate(text.charAt(cut - 1))
                && Character.isLowSurrogate(text.charAt(cut))) {
            cut--;
        }
        return text.substring(0, cut);
    }
}
