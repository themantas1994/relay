package dev.relay.workspace;

import com.jcraft.jsch.*;
import java.util.Base64;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;

final class HostConnection {
    interface Trust { boolean accept(String host, String fingerprint); }

    static Session connect(String host, int port, String user, String secret, String key, Trust trust) throws Exception {
        JSch client = new JSch();
        client.setHostKeyRepository(new HostKeyRepository() {
            public int check(String name, byte[] raw) {
                try {
                    byte[] digest = MessageDigest.getInstance("SHA-256").digest(raw);
                    String fingerprint = "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(digest);
                    return trust.accept(name, fingerprint) ? OK : CHANGED;
                } catch (Exception ex) { return CHANGED; }
            }
            public void add(HostKey k, UserInfo u) {}
            public void remove(String h, String t) {}
            public void remove(String h, String t, byte[] k) {}
            public String getKnownHostsRepositoryID() { return "Relay"; }
            public HostKey[] getHostKey() { return new HostKey[0]; }
            public HostKey[] getHostKey(String h, String t) { return new HostKey[0]; }
        });
        if (!key.trim().isEmpty()) {
            client.addIdentity("session", key.trim().concat("\n").getBytes(StandardCharsets.UTF_8), null,
                secret.isEmpty() ? null : secret.getBytes(StandardCharsets.UTF_8));
        }
        Session session = client.getSession(user, host, port);
        if (key.trim().isEmpty()) session.setPassword(secret);
        session.setConfig("PreferredAuthentications", key.trim().isEmpty() ? "password" : "publickey");
        session.setConfig("StrictHostKeyChecking", "yes");
        session.setServerAliveInterval(15000);
        try { session.connect(20000); return session; }
        catch (Exception ex) { session.disconnect(); throw ex; }
    }

    static String command(String directory, int agent) {
        String[] commands = {"codex", "claude"};
        return inProject(directory, commands[agent]);
    }

    static String signIn(String directory, int agent, boolean phone) {
        String[] commands = {
            "codex login --device-auth",
            phone ? "claude auth login" : "claude /login"
        };
        return inProject(directory, commands[agent]);
    }

    static String inProject(String directory, String executable) {
        if (!directory.startsWith("/") || directory.indexOf('\0') >= 0)
            throw new IllegalArgumentException("Enter an absolute project path");
        return "cd " + "'" + directory.replace("'", "'\\''") + "' && exec " + executable;
    }
}
