package io.rbgs.api.characters;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class CharacterSearchController {
    public static final String PATH = "/api/v1/characters/search";
    private static final Pattern QUERY = Pattern.compile("[\\p{L}\\p{M}']+( [\\p{L}\\p{M}']+)?");
    private static final int LIMIT = 12;
    private final RestClient client;
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(6, 6, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(12), Thread.ofPlatform().daemon().name("armory-search-", 0).factory());
    private final Cache<String, Results> cache = Caffeine.newBuilder()
            .maximumSize(2000).expireAfterWrite(Duration.ofMinutes(3)).build();
    private final Cache<String, AtomicInteger> requests = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(1)).build();

    public CharacterSearchController(RestClient.Builder builder) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(4));
        client = builder.clone().requestFactory(factory).build();
    }

    @PreDestroy void close() { workers.shutdownNow(); }

    public record Suggestion(String name, String region, String characterClass, int level) {}
    public record Results(List<Suggestion> characters, List<String> unavailableRegions) {}

    @GetMapping(PATH)
    public ResponseEntity<Results> search(@RequestParam String q) {
        if (q.length() > 100) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        String query = q.strip().toLowerCase(Locale.ROOT).replaceAll("\\s*-\\s*", " ").replaceAll("\\s+", " ");
        if (query.length() < 2 || !QUERY.matcher(query).matches())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var results = cache.get(query, this::lookup);
        if (!results.unavailableRegions().isEmpty()) {
            cache.invalidate(query);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(results);
        }
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofMinutes(1)).cachePublic()).body(results);
    }

    private Results lookup(String query) {
        if (requests.get("search", ignored -> new AtomicInteger()).incrementAndGet() > 120)
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
        try {
            var europe = CompletableFuture.supplyAsync(() -> regional(query, "eu"), workers);
            var america = CompletableFuture.supplyAsync(() -> regional(query, "us"), workers);
            var eu = europe.completeOnTimeout(null, 6, TimeUnit.SECONDS);
            var na = america.completeOnTimeout(null, 6, TimeUnit.SECONDS);
            return merge(query, eu.join(), na.join());
        } catch (RejectedExecutionException busy) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
    }

    private List<Suggestion> regional(String query, String area) {
        try {
            // The public Armory supports partial names. The authenticated profile API requires a full slug.
            String html = client.get().uri("https://worldofwarcraft.blizzard.com/en-us/forever/{area}/armory/character?q={name}",
                    area, query).header("User-Agent", "rbgs.io/1.0 (Forever character search)")
                    .retrieve().body(String.class);
            return html == null ? null : parse(html, area);
        } catch (RestClientException unavailable) {
            return null;
        }
    }

    static List<Suggestion> parse(String html, String area) {
        var doc = Jsoup.parse(html);
        var rows = doc.select("a.SortTable-row[href^=/forever/" + area + "/armory/character/]");
        if (rows.isEmpty() && !html.contains("/forever/" + area + "/armory")) return null;
        var found = new LinkedHashMap<String, Suggestion>();
        for (var row : rows) {
            var name = row.selectFirst(".Character-name");
            var details = row.selectFirst(".Character-level");
            if (name == null || details == null || details.selectFirst("b") == null) continue;
            String fullName = name.text();
            if (fullName.length() > 100 || !fullName.contains(" ") || !QUERY.matcher(fullName).matches()) continue;
            int level;
            try { level = Integer.parseInt(details.selectFirst("b").text()); }
            catch (NumberFormatException invalid) { continue; }
            if (level != WowCharacterService.PLAY_LEVEL) continue;
            found.putIfAbsent(fullName.toLowerCase(Locale.ROOT), new Suggestion(fullName,
                    area.equals("eu") ? "EU" : "NA", details.ownText(), level));
            if (found.size() >= LIMIT) break;
        }
        return List.copyOf(found.values());
    }

    static Results merge(String query, List<Suggestion> eu, List<Suggestion> na) {
        if (eu == null && na == null) throw new ResponseStatusException(HttpStatus.BAD_GATEWAY);
        var missing = new ArrayList<String>();
        if (eu == null) { missing.add("EU"); eu = List.of(); }
        if (na == null) { missing.add("NA"); na = List.of(); }
        var combined = new ArrayList<Suggestion>();
        for (int i = 0; i < Math.max(eu.size(), na.size()); i++) {
            if (i < eu.size()) combined.add(eu.get(i));
            if (i < na.size()) combined.add(na.get(i));
        }
        combined.sort(Comparator.comparing(s -> !s.name().equalsIgnoreCase(query)));
        return new Results(combined.stream().limit(LIMIT).toList(), missing);
    }
}
