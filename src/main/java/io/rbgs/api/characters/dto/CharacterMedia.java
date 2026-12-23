package io.rbgs.api.characters.dto;

import java.net.URI;
import java.util.List;

public record CharacterMedia(List<Asset> assets) {
    public record Asset(String key, String value) { }

    public String image(String key) {
        if (assets == null) return null;
        return assets.stream().filter(asset -> asset != null && key.equals(asset.key()))
                .map(Asset::value).filter(this::isBlizzardImage).findFirst().orElse(null);
    }

    private boolean isBlizzardImage(String value) {
        if (value == null) return false;
        try {
            URI uri = URI.create(value);
            String host = uri.getHost();
            return "https".equals(uri.getScheme()) && host != null && uri.getUserInfo() == null
                    && (host.endsWith(".worldofwarcraft.com") || host.endsWith(".blizzard.com")
                    || host.endsWith(".blizzardstatic.com") || host.endsWith(".battle.net"));
        } catch (IllegalArgumentException error) {
            return false;
        }
    }
}
