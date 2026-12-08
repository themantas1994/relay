package dev.relay.workspace;

import android.content.Context;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.KeyPair;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

final class PhoneWorkspace {
    static final String HOST = "127.0.0.1";
    static final int PORT = 18022;
    static final String PROJECT = "/data/data/com.termux/files/home/relay-project";

    private final Context context;
    PhoneWorkspace(Context context) { this.context = context; }

    private synchronized File identity() throws Exception {
        File directory = context.getNoBackupFilesDir();
        File file = new File(directory, "phone-identity");
        if (!file.exists()) {
            KeyPair pair = KeyPair.genKeyPair(new JSch(), KeyPair.ECDSA, 256);
            File temporary = File.createTempFile("identity-", ".tmp", directory);
            try {
                pair.writePrivateKey(temporary.getAbsolutePath());
                if (!temporary.renameTo(file)) throw new IOException("Could not save phone identity.");
            } finally { pair.dispose(); temporary.delete(); }
        }
        return file;
    }
    String key() throws Exception {
        return new String(Files.readAllBytes(identity().toPath()), StandardCharsets.UTF_8);
    }
    String installer() throws Exception {
        KeyPair pair = KeyPair.load(new JSch(), identity().getAbsolutePath());
        ByteArrayOutputStream publicKey = new ByteArrayOutputStream();
        try { pair.writePublicKey(publicKey, "relay-phone"); } finally { pair.dispose(); }
        try (InputStream input = context.getAssets().open("phone-setup.sh");
             BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            StringBuilder script = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) script.append(line).append('\n');
            return script.toString().replace("__RELAY_PUBLIC_KEY__", publicKey.toString("UTF-8").trim());
        }
    }
}
