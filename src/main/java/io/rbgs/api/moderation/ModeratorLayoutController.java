package io.rbgs.api.moderation;

import io.rbgs.api.identity.AccountService;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/moderation/layout")
@RequiredArgsConstructor
public class ModeratorLayoutController {
    private final AccountService accounts;
    private final JdbcTemplate db;

    record Layout(List<String> order, int row, int top, int bottom, int last) {
        boolean valid(boolean admin) {
            var allowed = admin ? Set.of("feed", "online", "tests", "users", "queue")
                                : Set.of("feed", "online", "tests", "queue");
            return order != null && order.size() == allowed.size() && allowed.equals(new HashSet<>(order))
                    && row >= 25 && row <= 75 && top >= 20 && top <= 80
                    && bottom >= 20 && last <= 100 && last - bottom >= 20
                    && (admin ? last <= 80 : last == 100);
        }
    }

    @GetMapping
    ResponseEntity<Layout> current(Authentication auth, CsrfToken token) {
        token.getToken();
        var user = accounts.currentUser(auth);
        var saved = db.query("""
                SELECT panel_order, row_split, top_split, bottom_split, last_split
                FROM rbgs.moderator_layouts WHERE account_id = ? AND account_role = ?
                """, (rs, i) -> new Layout(List.of(rs.getString(1).split(",")), rs.getInt(2),
                        rs.getInt(3), rs.getInt(4), rs.getInt(5)), user.id(), user.role());
        return saved.isEmpty() ? ResponseEntity.noContent().build() : ResponseEntity.ok(saved.getFirst());
    }

    @PutMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void save(Authentication auth, @RequestBody Layout layout) {
        var user = accounts.currentUser(auth);
        if (!layout.valid("ADMIN".equals(user.role()))) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        db.update("""
                INSERT INTO rbgs.moderator_layouts
                    (account_id, account_role, panel_order, row_split, top_split, bottom_split, last_split)
                VALUES (?,?,?,?,?,?,?)
                ON CONFLICT (account_id, account_role) DO UPDATE SET
                    panel_order = excluded.panel_order, row_split = excluded.row_split,
                    top_split = excluded.top_split, bottom_split = excluded.bottom_split, last_split = excluded.last_split
                """, user.id(), user.role(), String.join(",", layout.order()), layout.row(), layout.top(),
                layout.bottom(), layout.last());
    }
}
