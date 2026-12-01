package registrationtest.runapplication;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;

import org.json.JSONObject;

import registrationtest.utility.PropertiesUtil;

/**
 * One Mock MDS profile per new registration, copied from Default. Lost, update, and introducer
 * captures of that UIN reuse the same profile.
 */
public final class BiometricProfiles {

    private static final org.slf4j.Logger logger = org.slf4j.LoggerFactory.getLogger(BiometricProfiles.class);

    private static final Map<String, Issued> ISSUED = new HashMap<>();

    private BiometricProfiles() {
    }

    /** Persona shared by a new packet and the update/lost packets that must match it. */
    public static String persona(String fileName) {
        String name = fileName.replace(".json", "");
        if (name.startsWith("BioCorrection")) {
            return "biocorrection";
        }
        if (name.contains("Exception") || name.contains("BioExcep") || name.contains("GuardExcep")) {
            if (name.contains("Infant") || name.contains("Eye")) {
                return name.contains("Infant") ? "infant-exception" : "adult-eye";
            }
            if (name.contains("Minor") || name.contains("ChildMinor")) {
                return "minor-exception";
            }
            if (name.contains("Eye")) {
                return "adult-eye";
            }
            return "adult-hand";
        }
        if (name.contains("Infant")) {
            return "infant";
        }
        if (name.contains("Minor")) {
            return "minor";
        }
        if (name.contains("Adult")) {
            return "adult";
        }
        return name.toLowerCase();
    }

    public static String applyNewProfile(String jsonContent, String fileName) throws IOException {
        String profileId = createProfile(persona(fileName));
        return withIntroducer(put(jsonContent, null, profileId), fileName);
    }

    public static void remember(String fileName, String uin) {
        String key = persona(fileName);
        Issued issued = ISSUED.get(key);
        if (issued == null) {
            throw new IllegalStateException("No biometric profile was created for " + fileName);
        }
        issued.uin = uin;
        logger.info("Persona {} UIN {} profile {}", key, uin, issued.profileId);
    }

    /** Same biometric profile as the new packet, without requiring a UIN (biometric correction). */
    public static String applyStoredProfile(String jsonContent, String fileName) {
        Issued issued = ISSUED.get(persona(fileName));
        if (issued == null) {
            throw new IllegalStateException("No biometric profile for " + fileName);
        }
        return withIntroducer(put(jsonContent, null, issued.profileId), fileName);
    }

    public static String applyStoredIdentity(String jsonContent, String fileName) {
        Issued issued = ISSUED.get(persona(fileName));
        if (issued == null || issued.uin == null || issued.uin.isBlank()) {
            throw new IllegalStateException("No processed UIN for " + fileName
                    + ". Run the matching new registration first.");
        }
        return withIntroducer(put(jsonContent, issued.uin, issued.profileId), fileName);
    }

    /**
     * Adult persona whose UIN is typed as the introducer for this child or infant flow.
     * Null when the flow has no introducer.
     */
    static String introducerPersona(String fileName) {
        String name = fileName.replace(".json", "");
        if (!(name.contains("Child") || name.contains("Infant") || name.contains("Minor"))) {
            return null;
        }
        return "adult";
    }

    private static String withIntroducer(String jsonContent, String fileName) {
        String introducerKey = introducerPersona(fileName);
        if (introducerKey == null) {
            return jsonContent;
        }
        Issued introducer = ISSUED.get(introducerKey);
        if (introducer == null || introducer.uin == null || introducer.uin.isBlank()) {
            throw new IllegalStateException("No processed introducer UIN for " + fileName
                    + ". Run the matching adult registration first.");
        }
        JSONObject root = new JSONObject(jsonContent);
        JSONObject identity = root.getJSONObject("identity");
        identity.put("introducerProfile", introducer.profileId);
        identity.put("introducerUIN", introducer.uin);
        logger.info("Introducer for {} is persona {} UIN {} profile {}", fileName, introducerKey, introducer.uin,
                introducer.profileId);
        return root.toString();
    }

    private static String createProfile(String personaKey) throws IOException {
        Path runDir = MockMdsServer.runDirectory();
        Path source = runDir.resolve("Profile").resolve("Default");
        if (!Files.isDirectory(source)) {
            throw new IllegalStateException("Mock MDS Default profile was not found at " + source);
        }
        String profileId = personaKey + "-" + System.currentTimeMillis();
        Path target = runDir.resolve("Profile").resolve(profileId);
        copy(source, target);
        ISSUED.put(personaKey, new Issued(profileId));
        logger.info("Created Mock MDS profile {} for {}", profileId, personaKey);
        return profileId;
    }

    /** UIN issued for the New packet of this persona during the current run. */
    public static String uinFor(String fileName) {
        Issued issued = ISSUED.get(persona(fileName));
        if (issued == null || issued.uin == null || issued.uin.isBlank()) {
            return null;
        }
        return issued.uin;
    }

    private static void copy(Path source, Path target) throws IOException {
        try (Stream<Path> walk = Files.walk(source)) {
            for (Path path : walk.sorted(Comparator.naturalOrder()).toList()) {
                Path dest = target.resolve(source.relativize(path));
                if (Files.isDirectory(path)) {
                    Files.createDirectories(dest);
                } else {
                    Files.copy(path, dest);
                }
            }
        }
    }

    private static String put(String jsonContent, String uin, String profileId) {
        JSONObject root = new JSONObject(jsonContent);
        JSONObject identity = root.getJSONObject("identity");
        identity.put("profile", profileId);
        if (uin != null) {
            identity.put("UIN", uin);
        }
        return root.toString();
    }

    private static final class Issued {
        private final String profileId;
        private String uin;

        private Issued(String profileId) {
            this.profileId = profileId;
        }
    }

    static String waitSeconds() {
        try {
            String value = PropertiesUtil.getKeyValue("packet.uinWaitSeconds");
            return value == null || value.isBlank() ? "1800" : value.trim();
        } catch (IOException e) {
            return "1800";
        }
    }
}
