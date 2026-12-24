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
    record Change(String expectedRole, String role, List<String> expectedRoles, List<String> roles) {}
    record Assignment(String primary, boolean additionalTester) {
        static Assignment parse(String legacy, List<String> roles) {
            if (legacy != null && roles == null && EDITABLE.contains(legacy)) return new Assignment(legacy, false);
            if (legacy == null && roles != null && roles.stream().noneMatch(java.util.Objects::isNull)) {
                if (roles.size() == 1 && EDITABLE.contains(roles.getFirst())) return new Assignment(roles.getFirst(), false);
                if (roles.size() == 2 && roles.contains("MODERATOR") && roles.contains("TESTER"))
                    return new Assignment("MODERATOR", true);
            }
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
    }

    @GetMapping
    Directory directory(@RequestParam(defaultValue = "") String search, @RequestParam(defaultValue = "0") int page) {
        if (search.length() > 100 || page < 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var rows = db.query("""
                SELECT id, display_name, region, account_role, additional_tester FROM rbgs.accounts
                WHERE provider_issuer = ? AND strpos(lower(display_name), lower(?)) > 0
                ORDER BY lower(display_name), id LIMIT ? OFFSET ?
                """, (rs, i) -> new Profile(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4), rs.getBoolean(5)),
                ISSUER, search.strip(), SIZE + 1, (long) page * SIZE);
        return new Directory(rows.subList(0, Math.min(SIZE, rows.size())), rows.size() > SIZE);
    }

    @PutMapping("/{id}/role")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void change(Authentication authentication, @PathVariable UUID id, @RequestBody Change change) {
        var actor = accounts.currentUser(authentication);
        if (actor == null || !"ADMIN".equals(actor.role()) || id.equals(actor.id()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        if ((change.roles() == null) != (change.expectedRoles() == null))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var expected = Assignment.parse(change.expectedRole(), change.expectedRoles());
        var next = Assignment.parse(change.role(), change.roles());
        int updated = db.update("""
                UPDATE rbgs.accounts SET account_role = ?, additional_tester = ?, updated_at = CURRENT_TIMESTAMP
                WHERE id = ? AND provider_issuer = ? AND account_role = ? AND additional_tester = ?
                  AND EXISTS (SELECT 1 FROM rbgs.accounts WHERE id = ? AND account_role = 'ADMIN' AND account_status = 'ACTIVE')
                """, next.primary(), next.additionalTester(), id, ISSUER, expected.primary(), expected.additionalTester(), actor.id());
        if (updated != 1) throw new ResponseStatusException(HttpStatus.CONFLICT);
        log.info("Administrator {} changed account {} from {} to {}", actor.id(), id, expected, next);
    }
}
