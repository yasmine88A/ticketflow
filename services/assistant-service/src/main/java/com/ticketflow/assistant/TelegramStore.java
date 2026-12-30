package com.ticketflow.assistant;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnProperty(name = "ticketflow.telegram.enabled", havingValue = "true")
class TelegramStore {
    private final JdbcTemplate jdbc;
    private final SecureRandom random = new SecureRandom();

    TelegramStore(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Transactional
    public Code issue(String subject, Instant now) {
        lock();
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String value = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant expires = now.plusSeconds(600);
        jdbc.update("delete from telegram_link_code where owner_subject = ? or expires_at <= ?", subject, utc(now));
        jdbc.update("insert into telegram_link_code values (?, ?, ?)", subject, hash(value), utc(expires));
        return new Code(value, expires);
    }

    boolean linked(String subject) {
        return jdbc.queryForObject("select count(*) from telegram_link where owner_subject = ?", Integer.class, subject) > 0;
    }

    @Transactional
    public void revoke(String subject) {
        lock();
        jdbc.update("delete from telegram_link_code where owner_subject = ?", subject);
        jdbc.update("delete from telegram_link where owner_subject = ?", subject);
    }

    Optional<String> owner(long chat) {
        return jdbc.queryForList("select owner_subject from telegram_link where chat_id = ?", String.class, chat)
                .stream().findFirst();
    }

    @Transactional
    public Update accept(long id, long chat, String code, Instant now) {
        lock();
        jdbc.update("delete from telegram_update where processed_at < ?", utc(now.minusSeconds(86400)));
        if (jdbc.queryForObject("select count(*) from telegram_update where update_id = ?", Integer.class, id) > 0) {
            return Update.IGNORE;
        }
        int count = jdbc.queryForObject("select count(*) from telegram_update where chat_id = ? and processed_at >= ?",
                Integer.class, chat, utc(now.minusSeconds(60)));
        if (count >= 15) return Update.IGNORE;
        jdbc.update("insert into telegram_update values (?, ?, ?)", id, chat, utc(now));
        if (code == null) return Update.COMMAND;
        String digest = hash(code);
        var subject = jdbc.queryForList("select owner_subject from telegram_link_code where code_hash = ? and expires_at > ?",
                String.class, digest, utc(now)).stream().findFirst();
        if (subject.isEmpty()) return Update.INVALID_CODE;
        if (owner(chat).filter(existing -> !existing.equals(subject.get())).isPresent()) return Update.INVALID_CODE;
        jdbc.update("delete from telegram_link_code where code_hash = ?", digest);
        jdbc.update("delete from telegram_link where owner_subject = ?", subject.get());
        jdbc.update("insert into telegram_link values (?, ?)", subject.get(), chat);
        return Update.LINKED;
    }

    private void lock() {
        jdbc.queryForObject("select id from telegram_lock where id = 1 for update", Integer.class);
    }

    private static OffsetDateTime utc(Instant value) { return value.atOffset(ZoneOffset.UTC); }

    private static String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 indisponible", impossible);
        }
    }

    enum Update { IGNORE, COMMAND, LINKED, INVALID_CODE }
    record Code(String value, Instant expiresAt) {}
}
