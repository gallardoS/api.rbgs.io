package io.rbgs.api.identity;

import java.util.UUID;

public record Account(UUID id, String displayName, String region, String status, String role, boolean additionalTester) {
    public Account(UUID id, String displayName, String region, String status, String role) {
        this(id, displayName, region, status, role, false);
    }
}
