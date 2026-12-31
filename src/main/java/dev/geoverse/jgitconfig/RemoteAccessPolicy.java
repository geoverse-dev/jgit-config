package dev.geoverse.jgitconfig;

import java.net.URI;
import java.util.Set;

/** Exact destinations approved by the host; no credentials or transport-library types. */
public record RemoteAccessPolicy(Set<String> destinations, int timeoutSeconds) {
    public RemoteAccessPolicy {
        destinations = Set.copyOf(destinations);
        if (destinations.isEmpty() || timeoutSeconds < 1 || timeoutSeconds > 300) {
            throw new IllegalArgumentException("Remote policy requires destinations and a bounded timeout");
        }
        for (String destination : destinations) validate(destination);
    }

    public void check(String destination) {
        validate(destination);
        if (!destinations.contains(destination)) throw new SecurityException("Remote destination is not approved");
    }

    private static void validate(String value) {
        try {
            URI uri = URI.create(value);
            if (uri.getScheme() == null || !Set.of("https", "file").contains(uri.getScheme()) || uri.getRawUserInfo() != null
                    || uri.getRawQuery() != null || uri.getRawFragment() != null
                    || uri.getPath() == null || uri.getPath().isBlank()
                    || ("https".equals(uri.getScheme()) && (uri.getHost() == null || uri.getHost().isBlank()))
                    || ("file".equals(uri.getScheme()) && uri.getAuthority() != null)) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException e) {
            throw new SecurityException("Remote destination is invalid");
        }
    }
}
