package io.rbgs.api.moderation;

import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class ActivityController {
    private final JdbcTemplate db;

    record Online(String battleTag, String region, String companion) {}
    record Waiting(String battleTag, String character, String realm, String region, String queue,
                   String role, String characterClass, Instant enteredAt, Integer groupNumber) {}
    record Activity(Instant at, List<Online> online, List<Waiting> waiting) {}

    @GetMapping("/api/v1/moderation/activity")
    Activity activity() {
        var online = db.query("""
                SELECT a.display_name, a.region,
                    CASE WHEN bool_or(d.last_seen_at > now() - interval '45 seconds' AND d.last_seen_at <= now())
                         THEN 'CONNECTED' WHEN count(d.id) > 0 THEN 'OFFLINE' ELSE 'UNLINKED' END
                FROM rbgs.accounts a
                LEFT JOIN rbgs.devices d ON d.account_id = a.id AND d.revoked_at IS NULL AND d.expires_at > now()
                WHERE a.account_status = 'ACTIVE' AND a.provider_issuer = 'https://oauth.battle.net'
                  AND EXISTS (
                      SELECT 1 FROM rbgs.lobby_browser_presence b
                      JOIN rbgs.spring_session s ON s.primary_id = b.session_primary_id
                      WHERE b.account_id = a.id AND b.seen_at > now() - interval '30 seconds'
                        AND s.expiry_time > extract(epoch FROM now()) * 1000)
                GROUP BY a.id ORDER BY lower(a.display_name), a.id
                """, (rs, i) -> new Online(rs.getString(1), rs.getString(2), rs.getString(3)));
        var waiting = db.query("""
                SELECT a.display_name, c.name, c.realm, c.region, t.queue_type,
                       t.snapshot::jsonb->>'role', t.snapshot::jsonb->>'characterClass', t.entered_at,
                       CASE WHEN t.premade_entry_id IS NOT NULL
                            THEN dense_rank() OVER (ORDER BY t.premade_entry_id)::int END
                FROM rbgs.queue_tickets t
                JOIN rbgs.accounts a ON a.id = t.account_id
                JOIN rbgs.character_identities c ON c.id = t.character_id AND c.account_id = a.id
                WHERE t.state = 'QUEUED' AND t.source = 'FOREVER' AND NOT t.test_bot
                  AND a.provider_issuer = 'https://oauth.battle.net' AND a.account_status = 'ACTIVE'
                ORDER BY t.entered_at, t.account_id
                """, (rs, i) -> new Waiting(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7),
                        rs.getTimestamp(8).toInstant(), rs.getObject(9, Integer.class)));
        return new Activity(Instant.now(), online, waiting);
    }
}
