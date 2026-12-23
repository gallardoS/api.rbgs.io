package io.rbgs.api.characters;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.RestClient;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PublicCharacterControllerTests {
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer blizzard = MockRestServiceServer.bindTo(builder).build();
    private MockMvc mvc;

    @BeforeEach void setup() {
        var registration = ClientRegistration.withRegistrationId("battle-net")
                .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                .clientId("fixture").clientSecret("fixture").tokenUri("https://oauth.battle.net/token").build();
        var beans = new DefaultListableBeanFactory();
        beans.registerSingleton("clients", new InMemoryClientRegistrationRepository(registration));
        mvc = MockMvcBuilders.standaloneSetup(new PublicCharacterController(builder,
                beans.getBeanProvider(ClientRegistrationRepository.class))).build();
    }

    @Test void publicProfileNeedsNoLocalAccountOrGamesAndSeparatesRegions() throws Exception {
        blizzard.expect(requestTo("https://oauth.battle.net/token"))
                .andExpect(content().string("grant_type=client_credentials"))
                .andRespond(withSuccess("{\"access_token\":\"test\",\"expires_in\":3600}", MediaType.APPLICATION_JSON));
        blizzard.expect(requestTo("https://us.api.blizzard.com/profile/wow/character/ana-forever?namespace=profile-forever-us&locale=en_US"))
                .andExpect(header("Authorization", "Bearer test"))
                .andRespond(withSuccess("""
                        {"name":"Ana","surname":"Forever","level":60,"character_class":{"id":8,"name":"Mage"},
                         "race":{"name":"Human"},"gender":{"type":"FEMALE"},"id":1234,"guild":{"name":"Private"}}
                        """, MediaType.APPLICATION_JSON));
        blizzard.expect(requestTo("https://us.api.blizzard.com/profile/wow/character/ana-forever/character-media?namespace=profile-forever-us&locale=en_US"))
                .andExpect(header("Authorization", "Bearer test"))
                .andRespond(withSuccess("""
                        {"assets":[{"key":"avatar","value":"https://untrusted.example/avatar.jpg"},
                                   {"key":"avatar","value":"https://render.worldofwarcraft.com/hd.jpg"},
                                   {"key":"avatar-sd","value":"https://render.worldofwarcraft.com/sd.jpg"}]}
                        """, MediaType.APPLICATION_JSON));
        blizzard.expect(requestTo("https://eu.api.blizzard.com/profile/wow/character/ana-forever?namespace=profile-forever-eu&locale=en_GB"))
                .andRespond(withResourceNotFound());
        for (String region : new String[]{"na", "US"}) {
            mvc.perform(get(PublicCharacterController.PATH).param("region", region).param("name", "Ana-Forever"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Ana Forever"))
                    .andExpect(jsonPath("$.region").value("NA")).andExpect(jsonPath("$.playable_class.name").value("Mage"))
                    .andExpect(jsonPath("$.avatarHdUrl").value("https://render.worldofwarcraft.com/hd.jpg"))
                    .andExpect(jsonPath("$.avatarSdUrl").value("https://render.worldofwarcraft.com/sd.jpg"))
                    .andExpect(jsonPath("$.id").doesNotExist()).andExpect(jsonPath("$.guild").doesNotExist())
                    .andExpect(jsonPath("$.rating").doesNotExist());
        }
        mvc.perform(get(PublicCharacterController.PATH).param("region", "eu").param("name", "Ana Forever"))
                .andExpect(status().isNotFound());
        blizzard.verify();
    }

    @Test void otherLevelsAreUnavailableBeforeLoadingMedia() throws Exception {
        blizzard.expect(requestTo("https://oauth.battle.net/token"))
                .andRespond(withSuccess("{\"access_token\":\"test\",\"expires_in\":3600}", MediaType.APPLICATION_JSON));
        for (int level : new int[]{59, 61}) {
            blizzard.expect(requestTo("https://eu.api.blizzard.com/profile/wow/character/ana-test" + (level == 59 ? "a" : "b") + "?namespace=profile-forever-eu&locale=en_GB"))
                    .andRespond(withSuccess("{\"name\":\"Ana\",\"surname\":\"Test" + (level == 59 ? "a" : "b") + "\",\"level\":" + level + "}", MediaType.APPLICATION_JSON));
        }
        for (int level : new int[]{59, 61})
            mvc.perform(get(PublicCharacterController.PATH).param("region", "eu").param("name", "ana-test" + (level == 59 ? "a" : "b")))
                    .andExpect(status().isNotFound());
        blizzard.verify();
    }

    @Test void mediaFailurePreservesPublicProfile() throws Exception {
        blizzard.expect(requestTo("https://oauth.battle.net/token"))
                .andRespond(withSuccess("{\"access_token\":\"test\",\"expires_in\":3600}", MediaType.APPLICATION_JSON));
        blizzard.expect(requestTo("https://eu.api.blizzard.com/profile/wow/character/lz-lz?namespace=profile-forever-eu&locale=en_GB"))
                .andRespond(withSuccess("{\"name\":\"Lz\",\"surname\":\"Lz\",\"level\":60}", MediaType.APPLICATION_JSON));
        blizzard.expect(requestTo("https://eu.api.blizzard.com/profile/wow/character/lz-lz/character-media?namespace=profile-forever-eu&locale=en_GB"))
                .andRespond(withServerError());
        mvc.perform(get(PublicCharacterController.PATH).param("region", "eu").param("name", "lz-lz"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Lz Lz"))
                .andExpect(jsonPath("$.avatarHdUrl").doesNotExist()).andExpect(jsonPath("$.avatarSdUrl").doesNotExist());
        blizzard.verify();
    }

    @Test void invalidProfileDoesNotCallBlizzard() throws Exception {
        mvc.perform(get(PublicCharacterController.PATH).param("region", "eu").param("name", "../character"))
                .andExpect(status().isBadRequest());
        mvc.perform(get(PublicCharacterController.PATH).param("region", "other").param("name", "Ana-Forever"))
                .andExpect(status().isBadRequest());
        blizzard.verify();
    }
}
