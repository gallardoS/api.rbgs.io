package io.rbgs.api.characters;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.rbgs.api.characters.dto.CharacterMedia;
import io.rbgs.api.characters.dto.WowAccountProfile.NamedReference;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

/** Only public Armory fields. An Armory lookup never establishes ownership or links an account. */
@RestController
public class PublicCharacterController {
    public static final String PATH = "/api/v1/characters/public";
    private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{M}']+-[\\p{L}\\p{M}']+");
    private final Cache<Key, Optional<Profile>> profiles = Caffeine.newBuilder()
            .maximumSize(5000).expireAfterWrite(Duration.ofMinutes(5)).build();
    private final Cache<String, AtomicInteger> requests = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(1)).build();
    private final RestClient client;
    private final ObjectProvider<ClientRegistrationRepository> registrations;
    private String token;
    private Instant renewAt = Instant.MIN;

    public PublicCharacterController(RestClient.Builder builder, ObjectProvider<ClientRegistrationRepository> registrations) {
        this.client = builder.build();
        this.registrations = registrations;
    }

    private record Key(String region, String slug) {}
    private record Token(@JsonProperty("access_token") String value, @JsonProperty("expires_in") long expiresIn) {}
    private record Summary(String name, String surname, int level,
            @JsonProperty("character_class") NamedReference characterClass, NamedReference race, NamedReference gender) {}
    public record Profile(String name, String region, int level,
            @JsonProperty("playable_class") NamedReference playableClass,
            @JsonProperty("playable_race") NamedReference playableRace, NamedReference gender,
            String avatarHdUrl, String avatarSdUrl) {}

    @GetMapping(PATH)
    public ResponseEntity<Profile> profile(@RequestParam String region, @RequestParam String name) {
        String area = switch (region.toLowerCase(Locale.ROOT)) {
            case "eu" -> "eu";
            case "us", "na" -> "us";
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        };
        String slug = name.toLowerCase(Locale.ROOT).replace(' ', '-');
        if (slug.length() > 100 || !NAME.matcher(slug).matches()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var profile = profiles.get(new Key(area, slug), this::load)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofMinutes(2)).cachePublic()).body(profile);
    }

    private Optional<Profile> load(Key key) {
        // Bound provider traffic even when callers request many different names.
        if (requests.get("armory", ignored -> new AtomicInteger()).incrementAndGet() > 120)
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
        try {
            String bearer = applicationToken();
            var summary = client.get().uri(builder -> builder.scheme("https").host(key.region() + ".api.blizzard.com")
                    .path("/profile/wow/character/{slug}").queryParam("namespace", "profile-forever-" + key.region())
                    .queryParam("locale", key.region().equals("eu") ? "en_GB" : "en_US").build(key.slug()))
                    .headers(headers -> headers.setBearerAuth(bearer)).retrieve()
                    .onStatus(status -> status.value() == 404, (request, response) -> {
                        throw new MissingCharacter();
                    }).body(Summary.class);
            if (summary == null || summary.name() == null || summary.surname() == null
                    || !key.slug().equalsIgnoreCase(summary.name() + "-" + summary.surname()) || summary.level() < 1)
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY);
            if (summary.level() != WowCharacterService.PLAY_LEVEL) return Optional.empty();
            var media = portraits(key, bearer);
            return Optional.of(new Profile(summary.name() + " " + summary.surname(),
                    key.region().equals("eu") ? "EU" : "NA", summary.level(),
                    summary.characterClass(), summary.race(), summary.gender(),
                    media.image("avatar"), media.image("avatar-sd")));
        } catch (MissingCharacter missing) {
            return Optional.empty();
        } catch (RestClientResponseException error) {
            if (error.getStatusCode().value() == 401) invalidateToken();
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY);
        } catch (RestClientException error) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY);
        }
    }

    private CharacterMedia portraits(Key key, String bearer) {
        try {
            var media = client.get().uri(builder -> builder.scheme("https").host(key.region() + ".api.blizzard.com")
                    .path("/profile/wow/character/{slug}/character-media")
                    .queryParam("namespace", "profile-forever-" + key.region())
                    .queryParam("locale", key.region().equals("eu") ? "en_GB" : "en_US").build(key.slug()))
                    .headers(headers -> headers.setBearerAuth(bearer)).retrieve().body(CharacterMedia.class);
            if (media != null) return media;
        } catch (RestClientException unavailable) {
            // A missing portrait should not hide the rest of the profile.
        }
        return new CharacterMedia(java.util.List.of());
    }

    private static class MissingCharacter extends RuntimeException {}

    private synchronized void invalidateToken() { renewAt = Instant.MIN; }

    private synchronized String applicationToken() {
        if (Instant.now().isBefore(renewAt)) return token;
        var repository = registrations.getIfAvailable();
        var registration = repository == null ? null : repository.findByRegistrationId("battle-net");
        if (registration == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        var result = client.post().uri(registration.getProviderDetails().getTokenUri())
                .headers(headers -> headers.setBasicAuth(registration.getClientId(), registration.getClientSecret()))
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).body("grant_type=client_credentials")
                .retrieve().body(Token.class);
        if (result == null || result.value() == null || result.value().isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY);
        token = result.value();
        renewAt = Instant.now().plusSeconds(Math.max(0, result.expiresIn() - 60));
        return token;
    }
}
