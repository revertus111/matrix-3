package com.rs.login;

import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** Explicit, fail-closed private-network beta settings, independent of HOSTED. */
public final class PrivateBetaConfig {

    private static final boolean ENABLED = Boolean.getBoolean("slopscape.beta.private");
    private static final int ITERATIONS = 120000;
    private static final int MAX_INVITES = 64;
    private static final int MAX_FILE_BYTES = 16384;
    private static volatile PrivateBetaConfig active;
    private final InetAddress bindAddress;
    private final Map<String, Invite> invites;

    private PrivateBetaConfig(InetAddress bindAddress, Map<String, Invite> invites) {
        this.bindAddress = bindAddress;
        this.invites = Collections.unmodifiableMap(invites);
    }

    public static boolean enabled() {
        return ENABLED;
    }

    // Settings.init runs once for the game and again for the embedded login core.
    public static synchronized void initialize(boolean hosted, boolean spawn, boolean proxy, int worldId) {
        if (!ENABLED)
            return;
        if (hosted || spawn || proxy || worldId != 1)
            throw new IllegalStateException("Private beta requires embedded login, ordinary world 1, no proxy or spawn mode");
        if (active != null)
            return;
        try {
            Path root = absoluteProperty("slopscape.beta.root").toRealPath();
            if (!root.equals(Paths.get("").toRealPath()))
                throw new IllegalArgumentException("Private beta must run from its explicitly selected data root");
            Path file = absoluteProperty("slopscape.beta.invites");
            String address = System.getProperty("slopscape.beta.bind", "");
            InetAddress bind = privateAddress(address);
            if (bind == null)
                throw new IllegalArgumentException("Private beta requires an explicit private IPv4 bind");
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                    || Files.size(file) <= 0 || Files.size(file) > MAX_FILE_BYTES)
                throw new IllegalArgumentException("Missing or invalid private beta invite file");
            byte[] bytes = Files.readAllBytes(file);
            if (bytes.length > MAX_FILE_BYTES)
                throw new IllegalArgumentException("Private beta invite file is too large");
            Map<String, Invite> invites = parseInvites(new String(bytes, StandardCharsets.UTF_8));
            active = new PrivateBetaConfig(bind, invites);
            System.out.println("PRIVATE_BETA_READY approvedAccounts=" + invites.size() + " ordinaryRightsOnly=true");
        } catch (IOException | IllegalArgumentException e) {
            throw new IllegalStateException("Private beta startup rejected: check data root, bind address and invite file", e);
        }
    }

    private static Path absoluteProperty(String name) {
        String value = System.getProperty(name, "");
        if (value.isEmpty() || !Paths.get(value).isAbsolute())
            throw new IllegalArgumentException("Private beta requires absolute configuration paths");
        return Paths.get(value);
    }

    private static PrivateBetaConfig current() {
        PrivateBetaConfig value = active;
        if (value == null)
            throw new IllegalStateException("Private beta configuration not initialized");
        return value;
    }

    public static InetAddress gameBind(InetAddress fallback) {
        return ENABLED ? current().bindAddress : fallback;
    }

    public static String advertisedHost(String fallback) {
        return ENABLED ? current().bindAddress.getHostAddress() : fallback;
    }

    // Only explicit numeric RFC1918, CGNAT/Tailscale and loopback IPv4.
    // No names, wildcard, IPv6, link-local, or public address admission.
    static InetAddress privateAddress(String text) {
        if (text == null || text.length() > 15)
            return null;
        String[] parts = text.split("\\.", -1);
        if (parts.length != 4)
            return null;
        byte[] bytes = new byte[4];
        int[] octets = new int[4];
        for (int i = 0; i < parts.length; i++) {
            if (!parts[i].matches("0|[1-9][0-9]{0,2}"))
                return null;
            octets[i] = Integer.parseInt(parts[i]);
            if (octets[i] > 255)
                return null;
            bytes[i] = (byte) octets[i];
        }
        int a = octets[0], b = octets[1];
        if (!(a == 10 || a == 127 || a == 192 && b == 168
                || a == 172 && b >= 16 && b <= 31
                || a == 100 && b >= 64 && b <= 127))
            return null;
        try {
            return InetAddress.getByAddress(bytes);
        } catch (UnknownHostException impossible) {
            return null;
        }
    }

    public static boolean privatePeer(String address) {
        return privateAddress(address) != null;
    }

    private static final class Invite {
        final byte[] salt;
        final byte[] verifier;

        Invite(byte[] salt, byte[] verifier) {
            this.salt = salt;
            this.verifier = verifier;
        }
    }

    private static Map<String, Invite> parseInvites(String source) {
        Map<String, Invite> entries = new HashMap<>();
        for (String line : source.split("\\r?\\n", -1)) {
            if (line.isEmpty() || line.startsWith("#"))
                continue;
            String[] fields = line.split(":", -1);
            if (fields.length != 3 || !fields[0].matches("[a-z0-9][a-z0-9_]{0,10}[a-z0-9]")
                    || fields[0].contains("__") || !fields[1].matches("[0-9a-f]{32}")
                    || !fields[2].matches("[0-9a-f]{64}") || entries.size() >= MAX_INVITES
                    || entries.containsKey(fields[0]))
                throw new IllegalArgumentException("Invalid or duplicate private beta invite entry");
            entries.put(fields[0], new Invite(hex(fields[1]), hex(fields[2])));
        }
        if (entries.isEmpty())
            throw new IllegalArgumentException("Private beta requires at least one invite");
        return entries;
    }

    private static byte[] hex(String value) {
        byte[] out = new byte[value.length() / 2];
        for (int i = 0; i < out.length; i++)
            out[i] = (byte) Integer.parseInt(value.substring(i * 2, i * 2 + 2), 16);
        return out;
    }

    // The legacy decoder already hashes the password to lower-case SHA1.
    // The invite file stores a salted PBKDF2 verifier of that exact wire value,
    // never a plaintext password or the directly replayable legacy hash.
    public static boolean accepts(String username, String wireHash, String ip) {
        if (!ENABLED)
            return true;
        if (!privatePeer(ip) || username == null || wireHash == null || !wireHash.matches("[0-9a-f]{40}"))
            return false;
        Invite invite = current().invites.get(username);
        if (invite == null)
            return false;
        char[] password = wireHash.toCharArray();
        PBEKeySpec spec = new PBEKeySpec(password, invite.salt, ITERATIONS, 256);
        Arrays.fill(password, (char) 0);
        byte[] candidate = null;
        try {
            candidate = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            return MessageDigest.isEqual(invite.verifier, candidate);
        } catch (GeneralSecurityException e) {
            return false;
        } finally {
            spec.clearPassword();
            if (candidate != null)
                Arrays.fill(candidate, (byte) 0);
        }
    }
}
