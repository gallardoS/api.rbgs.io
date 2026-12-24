package io.rbgs.api.identity;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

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
class AccountRolesTests {
    @Autowired MockMvc mvc;
    @Autowired AccountService accounts;
    @Autowired JdbcTemplate db;
    @Autowired jakarta.persistence.EntityManager em;

    @Test void onlyAdminsCanChangeLowerRoles() throws Exception {
        String issuer = "https://oauth.battle.net", subject = UUID.randomUUID().toString();
        String path = "/api/v1/moderation/accounts";
        var login = oidcLogin().idToken(t -> t.issuer(issuer).subject(subject));
        var admin = accounts.upsert(issuer, subject, "AdminFixture");
        var target = accounts.upsert(issuer, UUID.randomUUID().toString(), subject + "#1");
        String url = path + "/" + target.id() + "/role";
        String grant = "{\"expectedRole\":\"USER\",\"role\":\"MODERATOR\"}";
        db.update("UPDATE rbgs.accounts SET account_role='MODERATOR' WHERE id=?", admin.id());
        em.clear();
        mvc.perform(get(path).with(login)).andExpect(status().isForbidden());
        mvc.perform(put(url).with(login).with(csrf()).contentType("application/json").content(grant)).andExpect(status().isForbidden());
        db.update("UPDATE rbgs.accounts SET account_role='ADMIN' WHERE id=?", admin.id());
        em.clear();
        mvc.perform(get(path).param("search", subject + "#").with(login)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(target.id().toString()))
                .andExpect(jsonPath("$.items[0].providerSubject").doesNotExist());
        mvc.perform(put(url).with(login).contentType("application/json").content(grant)).andExpect(status().isForbidden());
        mvc.perform(put(url).with(login).with(csrf()).contentType("application/json").content(grant.replace("MODERATOR","ADMIN")))
                .andExpect(status().isBadRequest());
        mvc.perform(put(path + "/" + admin.id() + "/role").with(login).with(csrf()).contentType("application/json").content(grant))
                .andExpect(status().isForbidden());
        mvc.perform(put(url).with(login).with(csrf()).contentType("application/json").content(grant)).andExpect(status().isNoContent());
        mvc.perform(put(url).with(login).with(csrf()).contentType("application/json").content(grant)).andExpect(status().isConflict());
        String both = """
                {"expectedRoles":["MODERATOR"],"roles":["TESTER","MODERATOR"]}
                """;
        mvc.perform(put(url).with(login).with(csrf()).contentType("application/json").content(both.replace("TESTER","ADMIN")))
                .andExpect(status().isBadRequest());
        mvc.perform(put(url).with(login).with(csrf()).contentType("application/json").content(both))
                .andExpect(status().isNoContent());
        mvc.perform(put(url).with(login).with(csrf()).contentType("application/json").content(both))
                .andExpect(status().isConflict());
        mvc.perform(get(path).param("search", subject + "#").with(login)).andExpect(jsonPath("$.items[0].roles[1]").value("TESTER"));
        mvc.perform(put(url).with(login).with(csrf()).contentType("application/json").content("""
                {"expectedRoles":["MODERATOR","TESTER"],"roles":["MODERATOR"]}
                """)).andExpect(status().isNoContent());
        mvc.perform(put(url).with(login).with(csrf()).contentType("application/json")
                .content("{\"expectedRole\":\"MODERATOR\",\"role\":\"USER\"}")).andExpect(status().isNoContent());
    }
}
