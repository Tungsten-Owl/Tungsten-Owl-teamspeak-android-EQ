package com.webspeak.ts3.core;

import java.util.List;
import java.util.concurrent.Executor;

/**
 * Downloads one avatar per connection, with a fresh session for every member.
 *
 * <p>Built to separate two explanations for "only the first avatar arrives":
 * the file name being wrong for some members, versus the server/our client only
 * allowing a single transfer per connection. Each member gets its own handshake,
 * so a shared-transfer-slot problem cannot appear, and the download itself uses
 * nothing but {@link Ts3Session#downloadAvatar}.
 */
public final class AvatarOneProbe {
    private static final Executor DIRECT = Runnable::run;

    public static void main(String[] args) throws Exception {
        String host = env("TS3_HOST", "127.0.0.1");
        int port = Integer.parseInt(env("TS3_PORT", "9987"));
        // Pass 1: collect the member list once.
        Ts3Session first = connect(host, port, "[Android] avatar-list");
        Thread.sleep(2500);
        List<MemberInfo> members = first.getMembers();
        System.out.println("MEMBERS=" + members.size());
        for (MemberInfo member : members) {
            System.out.println("MEMBER " + member.id + " " + member.nickname
                    + " flag=[" + member.avatarKey + "] file=["
                    + AvatarFileName.forMember(member) + "]");
        }
        first.disconnect();

        // Pass 2: one connection per member.
        for (MemberInfo member : members) {
            String file = AvatarFileName.forMember(member);
            if (file.isEmpty()) continue;
            Ts3Session session = connect(host, port, "[Android] avatar-one");
            try {
                Thread.sleep(1200);
                MemberInfo target = null;
                for (MemberInfo candidate : session.getMembers()) {
                    if (candidate.id == member.id) {
                        target = candidate;
                        break;
                    }
                }
                if (target == null) {
                    System.out.println("FRESH " + member.nickname + " -> not in list");
                    continue;
                }
                long started = System.currentTimeMillis();
                byte[] data = session.downloadAvatar(target);
                long elapsed = System.currentTimeMillis() - started;
                System.out.println("FRESH " + member.nickname
                        + " flag=[" + target.avatarKey + "]"
                        + " file=[" + AvatarFileName.forMember(target) + "]"
                        + " -> " + (data == null ? "NULL" : "BYTES=" + data.length)
                        + " in " + elapsed + "ms");
            } finally {
                session.disconnect();
            }
        }
        System.exit(0);
    }

    private static Ts3Session connect(String host, int port, String nickname) throws Exception {
        Ts3Session session = new Ts3Session(DIRECT, new VoiceEngine(null));
        session.connect(new Ts3Config(host, port, nickname, "", "", "",
                Ts3Identity.generate(8)));
        return session;
    }

    private static String env(String key, String fallback) {
        String value = System.getenv(key);
        return value == null || value.isEmpty() ? fallback : value;
    }
}
