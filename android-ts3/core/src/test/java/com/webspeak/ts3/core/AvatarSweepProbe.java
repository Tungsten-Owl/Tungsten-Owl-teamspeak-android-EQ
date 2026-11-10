package com.webspeak.ts3.core;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Executor;

/**
 * Downloads every member's avatar and prints where each one came from.
 *
 * <p>Mirrors the app's loader: the myTeamSpeak URL first (TS6 clients keep their
 * picture there), then channel 0's file area (TS3 clients), then nothing. Written
 * to chase "only one member's picture arrives, the rest stay on initials", so it
 * reports the per-member URL, the derived file name and the outcome.
 *
 * <pre>
 * TS3_HOST=<host> TS3_PORT=9987 ./gradlew :core:avatarSweepProbe
 * </pre>
 */
public final class AvatarSweepProbe {
    private static final Executor DIRECT = Runnable::run;

    public static void main(String[] args) throws Exception {
        String host = env("TS3_HOST", "127.0.0.1");
        int port = Integer.parseInt(env("TS3_PORT", "9987"));
        Ts3Session session = new Ts3Session(DIRECT, new VoiceEngine(null));
        try {
            session.connect(new Ts3Config(host, port, env("TS3_NICK", "[Android] avatar-sweep"),
                    "", "", "", Ts3Identity.generate(8)));
        } catch (Exception error) {
            System.out.println("CONNECT FAILED: " + error);
            System.exit(2);
            return;
        }
        // The directory fills asynchronously from the welcome sequence and the
        // follow-up clientlist/clientinfo refresh.
        Thread.sleep(3000);
        List<MemberInfo> members = session.getMembers();
        System.out.println("MEMBERS=" + members.size());
        int ok = 0;
        int failed = 0;
        for (MemberInfo member : members) {
            String file = AvatarFileName.forMember(member);
            System.out.println("--- " + member.nickname
                    + " id=" + member.id
                    + " flag=[" + member.avatarKey + "]"
                    + " url=[" + member.avatarUrl + "]"
                    + " file=[" + file + "]");
            long started = System.currentTimeMillis();
            byte[] data = session.downloadMyTeamSpeakAvatar(member.avatarUrl);
            String source = "cloud";
            if (data == null) {
                source = "file";
                data = session.downloadAvatar(member,
                        member.avatarKey == null || member.avatarKey.isEmpty() ? 1_500L : 5_000L);
            }
            long elapsed = System.currentTimeMillis() - started;
            if (data == null) {
                System.out.println("    NULL (" + source + " tried) in " + elapsed + "ms");
                failed++;
                continue;
            }
            System.out.println("    " + source.toUpperCase() + " BYTES=" + data.length
                    + " in " + elapsed + "ms sig=" + signature(data) + " " + dimensions(data));
            try {
                Files.write(Path.of("avatar-" + member.id + ".png"), data);
            } catch (Exception ignored) {
            }
            ok++;
        }
        System.out.println("RESULT ok=" + ok + " failed=" + failed);
        session.disconnect();
        System.exit(failed == 0 ? 0 : 1);
    }

    private static String signature(byte[] data) {
        if (data.length < 4) return "short";
        return String.format("%02x%02x%02x%02x", data[0], data[1], data[2], data[3]);
    }

    /** Prints the decoded size: a non-square avatar is what a naive stretch mangles. */
    private static String dimensions(byte[] data) {
        try {
            java.awt.image.BufferedImage image = javax.imageio.ImageIO.read(
                    new java.io.ByteArrayInputStream(data));
            if (image == null) return "size=?";
            return "size=" + image.getWidth() + "x" + image.getHeight();
        } catch (Throwable error) {
            return "size=?";
        }
    }

    private static String env(String key, String fallback) {
        String value = System.getenv(key);
        return value == null || value.isEmpty() ? fallback : value;
    }
}
