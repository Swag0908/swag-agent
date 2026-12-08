package com.swag.attachment;

import jakarta.annotation.PostConstruct;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 聊天附件的 JDBC 访问（MySQL）。
 * <p>
 * 与 {@code ChatHistoryRepository} 一样，不依赖 Flyway 迁移文件，启动时幂等建表；
 * 正文存 {@code MEDIUMTEXT}（服务层已限制字符数），因此不额外写服务器磁盘，
 * 部署迁移时也不需要同步附件目录。
 */
@Repository
public class AttachmentRepository {

    private static final String COLUMNS =
            "id, user_id, name, size_bytes, char_count, truncated, content, created_at";

    private static final RowMapper<AttachmentDO> MAPPER = (rs, i) -> new AttachmentDO(
            rs.getLong("id"),
            rs.getLong("user_id"),
            rs.getString("name"),
            rs.getLong("size_bytes"),
            rs.getInt("char_count"),
            rs.getBoolean("truncated"),
            rs.getString("content"),
            rs.getTimestamp("created_at").toLocalDateTime()
    );

    private final NamedParameterJdbcTemplate jdbc;

    public AttachmentRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @PostConstruct
    public void ensureSchema() {
        jdbc.getJdbcOperations().execute("""
                CREATE TABLE IF NOT EXISTS chat_attachment (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY,
                    user_id BIGINT NOT NULL,
                    name VARCHAR(255) NOT NULL,
                    size_bytes BIGINT NOT NULL,
                    char_count INT NOT NULL,
                    truncated TINYINT(1) NOT NULL DEFAULT 0,
                    content MEDIUMTEXT NOT NULL,
                    created_at DATETIME NOT NULL,
                    KEY idx_chat_attachment_user (user_id, created_at)
                ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4
                """);
    }

    public AttachmentDO insert(Long userId, String name, long sizeBytes, String content,
                               int charCount, boolean truncated, LocalDateTime now) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update("""
                        INSERT INTO chat_attachment
                            (user_id, name, size_bytes, char_count, truncated, content, created_at)
                        VALUES
                            (:userId, :name, :sizeBytes, :charCount, :truncated, :content, :now)
                        """,
                new MapSqlParameterSource()
                        .addValue("userId", userId)
                        .addValue("name", name)
                        .addValue("sizeBytes", sizeBytes)
                        .addValue("charCount", charCount)
                        .addValue("truncated", truncated)
                        .addValue("content", content)
                        .addValue("now", Timestamp.valueOf(now)),
                keyHolder,
                new String[]{"id"});
        return new AttachmentDO(keyHolder.getKey().longValue(), userId, name, sizeBytes,
                charCount, truncated, content, now);
    }

    /** 按 id 批量查询，同时限定 user_id，避免拿到别人的附件。 */
    public List<AttachmentDO> findByIds(Long userId, List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return jdbc.query("SELECT " + COLUMNS + " FROM chat_attachment"
                        + " WHERE user_id = :userId AND id IN (:ids)",
                new MapSqlParameterSource()
                        .addValue("userId", userId)
                        .addValue("ids", ids),
                MAPPER);
    }

    /** 删除当前用户自己的附件；返回实际删除行数。 */
    public int deleteOwned(Long id, Long userId) {
        return jdbc.update("DELETE FROM chat_attachment WHERE id = :id AND user_id = :userId",
                new MapSqlParameterSource().addValue("id", id).addValue("userId", userId));
    }

    /** 清理过期附件；定时任务每天执行一次。 */
    public int deleteOlderThan(LocalDateTime cutoff) {
        return jdbc.update("DELETE FROM chat_attachment WHERE created_at < :cutoff",
                new MapSqlParameterSource().addValue("cutoff", Timestamp.valueOf(cutoff)));
    }
}
