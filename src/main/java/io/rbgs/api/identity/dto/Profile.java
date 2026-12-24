package io.rbgs.api.identity.dto;

import java.util.UUID;
import java.util.List;

public record Profile(UUID id, String displayName, String region, String role, List<String> roles) {
    public Profile(UUID id, String displayName, String region, String role) {
        this(id, displayName, region, role, false);
    }

    public Profile(UUID id, String displayName, String region, String role, boolean additionalTester) {
        this(id, displayName, region, role, additionalTester ? List.of("MODERATOR", "TESTER") : List.of(role));
    }
}
