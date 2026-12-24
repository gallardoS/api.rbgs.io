package io.rbgs.api.moderation;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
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
class ModeratorLayoutTests {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired AccountService accounts;
    @Autowired jakarta.persistence.EntityManager em;

    @Test void isolatesLayoutsAndValidatesPanelOrderAndBounds() throws Exception {
        String issuer = "https://oauth.battle.net", path = "/api/v1/moderation/layout";
        String first = UUID.randomUUID().toString(), second = UUID.randomUUID().toString();
        var login = oidcLogin().idToken(t -> t.issuer(issuer).subject(first));
        var other = oidcLogin().idToken(t -> t.issuer(issuer).subject(second));
        var id = accounts.upsert(issuer, first, "First").id();
        var id2 = accounts.upsert(issuer, second, "Second").id();
        String body = """
                {"order":["queue","online","feed","tests"],"row":50,"top":55,"bottom":45,"last":100}
                """;
        mvc.perform(get(path).with(login)).andExpect(status().isForbidden());
        db.update("UPDATE rbgs.accounts SET account_role='MODERATOR' WHERE id IN (?,?)", id, id2);
        em.clear();
        mvc.perform(put(path).with(login).contentType("application/json").content(body)).andExpect(status().isForbidden());
        for (String invalid : new String[]{body.replace("queue","users"), body.replace("queue","tests"), body.replace("55","99")})
            mvc.perform(put(path).with(login).with(csrf()).contentType("application/json").content(invalid))
                    .andExpect(status().isBadRequest());
        for (int split : new int[]{55,60})
            mvc.perform(put(path).with(login).with(csrf()).contentType("application/json").content(body.replace("55",""+split)))
                    .andExpect(status().isNoContent());
        mvc.perform(get(path).with(login)).andExpect(jsonPath("$.top").value(60)).andExpect(jsonPath("$.order[0]").value("queue"));
        mvc.perform(get(path).with(other)).andExpect(status().isNoContent());
        db.update("UPDATE rbgs.accounts SET account_role='ADMIN' WHERE id=?", id);
        em.clear();
        mvc.perform(get(path).with(login)).andExpect(status().isNoContent());
        mvc.perform(put(path).with(login).with(csrf()).contentType("application/json")
                .content(body.replace("100","70").replace("\"tests\"","\"tests\",\"users\"")))
                .andExpect(status().isNoContent());
    }
}
