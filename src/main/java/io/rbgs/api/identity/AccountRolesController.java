package io.rbgs.api.identity;

import io.rbgs.api.identity.dto.Profile;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/moderation/accounts")
@RequiredArgsConstructor
@Slf4j
public class AccountRolesController {
    private static final String ISSUER = "https://oauth.battle.net";
    private static final Set<String> EDITABLE = Set.of("USER", "TESTER", "MODERATOR");
    private static final int SIZE = 20;
    private final JdbcTemplate db;
    private final AccountService accounts;

    record Directory(List<Profile> items, boolean hasMore) {}
    record Change(String expectedRole, String role) {}

    @GetMapping
    Directory directory(@RequestParam(defaultValue = "") String search, @RequestParam(defaultValue = "0") int page) {
        if (search.length() > 100 || page < 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var rows = db.query("""
                SELECT id, display_name, region, account_role FROM rbgs.accounts
                WHERE provider_issuer = ? AND strpos(lower(display_name), lower(?)) > 0
                ORDER BY lower(display_name), id LIMIT ? OFFSET ?
                """, (rs, i) -> new Profile(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4)),
                ISSUER, search.strip(), SIZE + 1, (long) page * SIZE);
        return new Directory(rows.subList(0, Math.min(SIZE, rows.size())), rows.size() > SIZE);
    }

    @PutMapping("/{id}/role")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void change(Authentication authentication, @PathVariable UUID id, @RequestBody Change change) {
        var actor = accounts.currentUser(authentication);
        if (actor == null || !"ADMIN".equals(actor.role()) || id.equals(actor.id()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        if (change.role() == null || change.expectedRole() == null ||
                !EDITABLE.contains(change.role()) || !EDITABLE.contains(change.expectedRole()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        int updated = db.update("""
                UPDATE rbgs.accounts SET account_role = ?, updated_at = CURRENT_TIMESTAMP
                WHERE id = ? AND provider_issuer = ? AND account_role = ?
                  AND EXISTS (SELECT 1 FROM rbgs.accounts WHERE id = ? AND account_role = 'ADMIN' AND account_status = 'ACTIVE')
                """, change.role(), id, ISSUER, change.expectedRole(), actor.id());
        if (updated != 1) throw new ResponseStatusException(HttpStatus.CONFLICT);
        log.info("Administrator {} changed account {} from {} to {}", actor.id(), id, change.expectedRole(), change.role());
    }
}
