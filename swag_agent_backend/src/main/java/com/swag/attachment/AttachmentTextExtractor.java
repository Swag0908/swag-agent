package com.swag.attachment;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;

/**
 * 把上传的文本类文件解码成可注入模型的字符串。
 * <p>
 * 设计原则：
 * <ul>
 *   <li>只接收白名单扩展名，避免把 PDF、图片、压缩包等二进制内容当文本塞给模型；</li>
 *   <li>先按 UTF-8 严格解码，失败再尝试 GB18030（兼容 Windows/中文旧文件）；</li>
 *   <li>文件里的 NUL 字节视为二进制；</li>
 *   <li>隐藏文件、密钥证书类文件直接拒绝，避免误传敏感内容；</li>
 *   <li>超长正文按字符截断，并返回原始字符数，让前端能提示“已截断”。</li>
 * </ul>
 */
final class AttachmentTextExtractor {

    /** UTF-8 BOM 字符；用转义写法避免源码里出现不可见字符。 */
    private static final int BOM_CODE_POINT = 0xFEFF;

    /** 允许的扩展名（小写）。 */
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(
            "txt", "text", "md", "markdown", "mdx", "rst", "log", "out",
            "json", "jsonl", "ndjson", "csv", "tsv", "yaml", "yml", "toml",
            "xml", "html", "htm", "css", "scss", "sass", "less",
            "js", "mjs", "cjs", "jsx", "ts", "tsx", "vue", "svelte", "astro",
            "java", "kt", "kts", "groovy", "scala", "py", "pyi", "rb", "go", "rs",
            "c", "h", "cc", "cpp", "cxx", "hpp", "hh", "cs", "fs", "swift",
            "m", "mm", "php", "sh", "bash", "zsh", "fish", "ps1", "bat", "cmd",
            "sql", "properties", "conf", "config", "ini", "cfg", "gradle",
            "patch", "diff", "tex", "proto", "graphql", "gql", "sol", "lua",
            "pl", "r", "dart", "ex", "exs", "erl", "clj", "cljs", "hs", "ml",
            "nim", "zig", "tf", "hcl", "srt", "vtt"
    );

    /** 没有扩展名、但确实是文本的常见文件名。 */
    private static final Set<String> ALLOWED_BASENAMES = Set.of(
            "dockerfile", "makefile", "readme", "license", "procfile",
            "gemfile", "rakefile", "justfile", "pom", "build"
    );

    /** 密钥 / 证书 / 凭据类扩展名，任何时候都不接收。 */
    private static final Set<String> DENIED_EXTENSIONS = Set.of(
            "pem", "key", "p12", "pfx", "jks", "keystore", "crt", "cer",
            "der", "kdbx", "gpg", "asc", "env"
    );

    /** 常见私钥文件名。 */
    private static final Set<String> DENIED_BASENAMES = Set.of(
            "id_rsa", "id_ed25519", "id_ecdsa", "credentials", ".env"
    );

    private AttachmentTextExtractor() {
    }

    /** 提取结果；{@code ok()} 为 false 时 {@code error} 是给前端看的中文原因。 */
    record Extraction(String content, int charCount, boolean truncated, String error) {

        static Extraction ok(String content, int charCount, boolean truncated) {
            return new Extraction(content, charCount, truncated, null);
        }

        static Extraction invalid(String error) {
            return new Extraction(null, 0, false, error);
        }

        boolean ok() {
            return error == null && content != null;
        }
    }

    /**
     * 解析一个文件。
     *
     * @param fileName 展示名（允许 {@code docs/a.md} 这种相对路径）
     * @param bytes    原始字节
     * @param maxChars 本次允许注入的最大字符数（还应叠加总预算）
     */
    static Extraction extract(String fileName, byte[] bytes, int maxChars) {
        if (bytes == null || bytes.length == 0) {
            return Extraction.invalid("文件为空");
        }
        if (maxChars <= 0) {
            return Extraction.invalid("本次上传的附件总字数已达到上限");
        }
        String baseName = baseName(fileName);
        if (baseName.isEmpty()) {
            return Extraction.invalid("文件名不能为空");
        }
        if (baseName.startsWith(".") || DENIED_BASENAMES.contains(baseName)) {
            return Extraction.invalid("出于安全考虑，不接受隐藏文件或密钥文件：" + fileName);
        }
        String extension = extensionOf(baseName);
        if (DENIED_EXTENSIONS.contains(extension)) {
            return Extraction.invalid("出于安全考虑，不接受密钥/证书类文件：" + fileName);
        }
        if (extension.isEmpty()) {
            if (!ALLOWED_BASENAMES.contains(baseName)) {
                return Extraction.invalid("不支持的文件类型，请上传文本类文件：" + fileName);
            }
        } else if (!ALLOWED_EXTENSIONS.contains(extension)) {
            return Extraction.invalid("不支持的文件类型 ." + extension + "，请上传文本类文件");
        }
        if (containsNullByte(bytes)) {
            return Extraction.invalid("检测到二进制内容，仅支持文本类文件：" + fileName);
        }

        String decoded = decodeStrict(bytes);
        if (decoded == null) {
            return Extraction.invalid("无法按 UTF-8 / GB18030 解码，可能不是文本文件：" + fileName);
        }
        String text = decoded.replace("\r\n", "\n").replace('\r', '\n');
        if (!text.isEmpty() && text.charAt(0) == (char) BOM_CODE_POINT) {
            text = text.substring(1);
        }
        if (text.isBlank()) {
            return Extraction.invalid("文件没有可读取的文本内容：" + fileName);
        }

        int charCount = text.length();
        boolean truncated = charCount > maxChars;
        String content = truncated ? safePrefix(text, maxChars) : text;
        return Extraction.ok(content, charCount, truncated);
    }

    /**
     * 把前端传来的相对路径整理成安全、可展示的文件名。
     * <p>
     * 这里不做磁盘写入，但仍去掉绝对路径、空段、{@code .}/{@code ..} 和控制字符，
     * 避免日志/提示词里出现路径穿越或不可见字符。无法安全整理时抛 IllegalArgumentException。
     */
    static String sanitizeDisplayName(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("文件名不能为空");
        }
        String normalized = raw.replace('\\', '/');
        String[] segments = normalized.split("/");
        StringBuilder sb = new StringBuilder();
        for (String segment : segments) {
            String cleaned = cleanSegment(segment);
            if (cleaned.isEmpty()) {
                continue;
            }
            if (!sb.isEmpty()) {
                sb.append('/');
            }
            sb.append(cleaned);
        }
        if (sb.isEmpty()) {
            throw new IllegalArgumentException("文件名不合法：" + raw);
        }
        // 展示名最多 255 字符，和常见数据库/界面字段一致；保留扩展名。
        if (sb.length() > 255) {
            sb.setLength(255);
        }
        return sb.toString();
    }

    private static String cleanSegment(String segment) {
        String trimmed = segment.trim();
        if (trimmed.equals(".") || trimmed.equals("..")) {
            return "";
        }
        StringBuilder sb = new StringBuilder(trimmed.length());
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (Character.isISOControl(c) || c == ':') {
                continue;
            }
            sb.append(c);
        }
        return sb.toString().trim();
    }

    /** 取最后一个路径段的小写形式，用于扩展名/私钥文件名判断。 */
    private static String baseName(String fileName) {
        String normalized = fileName == null ? "" : fileName.replace('\\', '/');
        int slash = normalized.lastIndexOf('/');
        return (slash >= 0 ? normalized.substring(slash + 1) : normalized).trim().toLowerCase(Locale.ROOT);
    }

    private static String extensionOf(String baseName) {
        int dot = baseName.lastIndexOf('.');
        // dot=0 表示以点开头（隐藏文件），在调用方已拒绝
        return dot <= 0 || dot == baseName.length() - 1 ? "" : baseName.substring(dot + 1);
    }

    private static boolean containsNullByte(byte[] bytes) {
        for (byte b : bytes) {
            if (b == 0) {
                return true;
            }
        }
        return false;
    }

    /** 依次尝试 UTF-8 / GB18030；都失败返回 null。 */
    private static String decodeStrict(byte[] bytes) {
        String utf16 = decodeUtf16WithBom(bytes);
        if (utf16 != null) {
            return utf16;
        }
        for (Charset charset : new Charset[]{StandardCharsets.UTF_8, Charset.forName("GB18030")}) {
            try {
                return charset.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(bytes))
                        .toString();
            }
            catch (CharacterCodingException ignored) {
                // 尝试下一个编码
            }
        }
        return null;
    }

    /** 带 BOM 的 UTF-8/UTF-16 文件很常见，先按 BOM 解码，避免误判。 */
    private static String decodeUtf16WithBom(byte[] bytes) {
        if (bytes.length >= 3
                && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF) {
            try {
                return StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(bytes, 3, bytes.length - 3))
                        .toString();
            }
            catch (CharacterCodingException ignored) {
                return null;
            }
        }
        if (bytes.length >= 2) {
            if ((bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xFE) {
                return new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16LE);
            }
            if ((bytes[0] & 0xFF) == 0xFE && (bytes[1] & 0xFF) == 0xFF) {
                return new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16BE);
            }
        }
        return null;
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
