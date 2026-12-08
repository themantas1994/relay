package dev.relay.workspace;

import com.jcraft.jsch.ChannelExec;
import com.jcraft.jsch.Session;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

final class TeamTurn {
    private volatile boolean cancelled;
    void cancel() { cancelled = true; }

    String runCommand(Session session, String command, String prompt) throws Exception {
        return runCommand(session,command,prompt,5,null);
    }
    String runCommand(Session session,String command,String prompt,int timeoutMinutes,AgentStream stream) throws Exception {
        byte[] input = prompt.getBytes(StandardCharsets.UTF_8);
        if (input.length > 512 * 1024) throw new IOException("Thread is full. Start a new discussion.");
        ChannelExec channel = (ChannelExec)session.openChannel("exec");
        Capture reply = new Capture(128 * 1024);
        Capture diagnostics = new Capture(4096);
        try {
            channel.setCommand(command);
            channel.setInputStream(new ByteArrayInputStream(input));
            channel.setOutputStream(stream==null ? reply : stream);
            channel.setErrStream(diagnostics);
            if (cancelled) throw new IOException("Discussion stopped.");
            channel.connect(15000);
            long start = System.nanoTime();
            while (!channel.isClosed()) {
                if (cancelled) throw new IOException("Discussion stopped.");
                if (System.nanoTime() - start > TimeUnit.MINUTES.toNanos(timeoutMinutes))
                    throw new IOException("The agent timed out. Retry its turn to continue.");
                Thread.sleep(100);
            }
            if (channel.getExitStatus() != 0)
                throw new IOException("CLI exit " + channel.getExitStatus() + ". " + diagnostics.text());
            if (stream!=null) return stream.result();
            if (reply.overflow) throw new IOException("Output exceeded 128 KiB. Start a more focused discussion.");
            String message = reply.text();
            if (message.isEmpty()) throw new IOException("The CLI returned an empty reply.");
            return message;
        } finally { channel.disconnect(); }
    }

    private static final class Capture extends OutputStream {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final int limit;
        boolean overflow;
        Capture(int limit) { this.limit = limit; }
        @Override public synchronized void write(int value) {
            if (bytes.size() < limit) bytes.write(value); else overflow = true;
        }
        @Override public synchronized void write(byte[] data, int offset, int length) {
            int keep = Math.min(length, limit - bytes.size());
            bytes.write(data, offset, keep);
            if (keep < length) overflow = true;
        }
        synchronized String text() { return new String(bytes.toByteArray(), StandardCharsets.UTF_8).trim(); }
    }
}
