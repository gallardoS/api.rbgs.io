package io.rbgs.api.moderation;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import io.rbgs.api.identity.AccountService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ActivityTests {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired AccountService accounts;
    @Autowired jakarta.persistence.EntityManager em;

    @Test void onlyModeratorsSeeRecentUniquePlayersAndRealWaitingTickets() throws Exception {
        String issuer = "https://oauth.battle.net", subject = UUID.randomUUID().toString();
        String path = "/api/v1/moderation/activity";
        var login = oidcLogin().idToken(t -> t.issuer(issuer).subject(subject));
        var id = accounts.upsert(issuer, subject, "Activity#9876").id();
        mvc.perform(get(path).with(login)).andExpect(status().isForbidden());
        db.update("UPDATE rbgs.accounts SET account_role='MODERATOR' WHERE id=?", id);
        em.clear();
        for (int i = 0; i < 2; i++) {
            var session = UUID.randomUUID().toString();
            db.update("INSERT INTO rbgs.spring_session VALUES (?,?,0,0,600,?,?)",
                    session, session, System.currentTimeMillis() + 600000, subject);
            db.update("INSERT INTO rbgs.lobby_browser_presence VALUES (?,?,now())", session, id);
        }
        var device = UUID.randomUUID();
        var season = UUID.randomUUID();
        var character = UUID.randomUUID();
        db.update("""
                INSERT INTO rbgs.devices(id, account_id, token_hash, created_at, expires_at, last_seen_at)
                VALUES (?,?,?,now(),now()+interval '1 hour',now())
                """, device, id, subject);
        db.update("INSERT INTO rbgs.seasons(id,name,kind,rating_subject_type) VALUES (?,'Activity','BETA','ACCOUNT')", season);
        db.update("""
                INSERT INTO rbgs.character_identities(id,account_id,product,region,source,name,realm)
                VALUES (?,?,'WOW_FOREVER','EU','DECLARED','Example','Realm')
                """, character, id);
        db.update("""
                INSERT INTO rbgs.queue_tickets(id,account_id,character_id,season_id,queue_type,state,entered_at,
                    snapshot,source,season_version,selection_version,companion_device_id)
                VALUES (?,?,?,?,'SOLO','QUEUED',now(),'{"role":"DPS","characterClass":"MAGE"}','FOREVER',1,1,?)
                """, UUID.randomUUID(), id, character, season, device);
        String online = "$.online[?(@.battleTag == 'Activity#9876')]";
        String waiting = "$.waiting[?(@.battleTag == 'Activity#9876')]";
        mvc.perform(get(path).with(login)).andExpect(status().isOk())
                .andExpect(jsonPath(online + ".companion").value(org.hamcrest.Matchers.contains("CONNECTED")))
                .andExpect(jsonPath(waiting + ".queue").value(org.hamcrest.Matchers.contains("SOLO")));
        db.update("UPDATE rbgs.lobby_browser_presence SET seen_at=now()-interval '31 seconds' WHERE account_id=?", id);
        db.update("UPDATE rbgs.queue_tickets SET state='CANCELLED' WHERE account_id=?", id);
        mvc.perform(get(path).with(login)).andExpect(jsonPath(online).isEmpty()).andExpect(jsonPath(waiting).isEmpty());
    }
}
