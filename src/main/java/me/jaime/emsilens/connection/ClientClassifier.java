package me.jaime.emsilens.connection;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

public final class ClientClassifier {
    private static final String NOT_DETECTED = "Not detected";

    public ClientClassification classify(
        final String clientBrand,
        final Collection<String> modIdentifiers,
        final boolean bedrock
    ) {
        Objects.requireNonNull(modIdentifiers, "modIdentifiers");

        final String brand = clientBrand == null ? "" : clientBrand.trim();
        final String normalizedBrand = brand.toLowerCase(Locale.ROOT);
        final Set<String> normalizedIdentifiers = new TreeSet<>();
        modIdentifiers.stream()
            .filter(Objects::nonNull)
            .map(value -> value.toLowerCase(Locale.ROOT))
            .forEach(normalizedIdentifiers::add);

        final List<DetectionEvidence> evidence = new ArrayList<>();
        if (bedrock) {
            evidence.add(new DetectionEvidence("bedrock-api"));
            if (!brand.isBlank()) evidence.add(new DetectionEvidence("brand-declared", brand));
            return new ClientClassification(
                ClientPlatform.BEDROCK,
                "Geyser/Floodgate",
                "Bedrock",
                Confidence.HIGH,
                evidence
            );
        }

        String family = "Unknown";
        Confidence confidence = Confidence.UNKNOWN;

        if (brand.isBlank()) {
            evidence.add(new DetectionEvidence("no-brand"));
        } else if (containsAny(normalizedBrand, "lunarclient", "lunar client", "lunar")) {
            family = "Lunar Client";
            confidence = Confidence.MEDIUM;
            evidence.add(new DetectionEvidence("known-brand", family));
        } else if (containsAny(normalizedBrand, "badlion")) {
            family = "Badlion Client";
            confidence = Confidence.MEDIUM;
            evidence.add(new DetectionEvidence("known-brand", family));
        } else if (containsAny(normalizedBrand, "feather")) {
            family = "Feather Client";
            confidence = Confidence.MEDIUM;
            evidence.add(new DetectionEvidence("known-brand", family));
        } else if (containsAny(normalizedBrand, "labymod", "laby")) {
            family = "LabyMod";
            confidence = Confidence.MEDIUM;
            evidence.add(new DetectionEvidence("known-brand", family));
        } else if (containsAny(normalizedBrand, "vanilla")) {
            family = "Vanilla";
            confidence = Confidence.LOW;
            evidence.add(new DetectionEvidence("vanilla-spoofable"));
        } else {
            family = brand;
            confidence = Confidence.LOW;
            evidence.add(new DetectionEvidence("unknown-brand", brand));
        }

        final String loader = detectLoader(normalizedBrand, normalizedIdentifiers);
        if (!NOT_DETECTED.equals(loader)) {
            evidence.add(new DetectionEvidence("loader-signal", loader));
            confidence = stronger(confidence, Confidence.MEDIUM);
            if (
                family.equals("Vanilla")
                    || family.equals("Unknown")
                    || family.equals(brand)
                        && containsAny(normalizedBrand, "fabric", "forge", "fml", "quilt")
            ) {
                family = loader;
            }
        }

        final String identifiedClient = detectKnownClientIdentifier(normalizedIdentifiers);
        if (identifiedClient != null) {
            evidence.add(new DetectionEvidence("client-signal", identifiedClient));
            family = identifiedClient;
            confidence = stronger(confidence, Confidence.MEDIUM);
        }

        return new ClientClassification(
            ClientPlatform.JAVA,
            family,
            loader,
            confidence,
            evidence
        );
    }

    private static String detectLoader(final String brand, final Set<String> identifiers) {
        if (containsAny(brand, "neoforge") || hasPrefix(identifiers, "neoforge:", "neoforged:")) {
            return "NeoForge";
        }
        if (containsAny(brand, "forge", "fml") || hasPrefix(identifiers, "forge:", "fml:")) {
            return "Forge";
        }
        if (containsAny(brand, "quilt") || hasPrefix(identifiers, "quilt:")) return "Quilt";
        if (containsAny(brand, "fabric") || hasPrefix(identifiers, "fabric:")) return "Fabric";
        return NOT_DETECTED;
    }

    private static String detectKnownClientIdentifier(final Set<String> identifiers) {
        if (hasPrefix(identifiers, "labymod3:", "labymod:")) return "LabyMod";
        if (hasPrefix(identifiers, "lunarclient:", "lunar:")) return "Lunar Client";
        if (hasPrefix(identifiers, "badlion:", "badlionclient:")) return "Badlion Client";
        if (hasPrefix(identifiers, "feather:")) return "Feather Client";
        return null;
    }

    private static boolean containsAny(final String value, final String... needles) {
        for (String needle : needles) {
            if (value.contains(needle)) return true;
        }
        return false;
    }

    private static boolean hasPrefix(final Set<String> identifiers, final String... prefixes) {
        for (String identifier : identifiers) {
            for (String prefix : prefixes) {
                if (identifier.startsWith(prefix)) return true;
            }
        }
        return false;
    }

    private static Confidence stronger(final Confidence left, final Confidence right) {
        return rank(left) >= rank(right) ? left : right;
    }

    private static int rank(final Confidence confidence) {
        return switch (confidence) {
            case HIGH -> 3;
            case MEDIUM -> 2;
            case LOW -> 1;
            case UNKNOWN -> 0;
        };
    }
}
