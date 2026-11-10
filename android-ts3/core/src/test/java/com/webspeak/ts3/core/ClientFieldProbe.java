package com.webspeak.ts3.core;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Executor;

import com.github.manevolent.ts3j.command.Command;
import com.github.manevolent.ts3j.command.SingleCommand;
import com.github.manevolent.ts3j.command.parameter.CommandSingleParameter;
import com.github.manevolent.ts3j.protocol.ProtocolRole;

/**
 * Prints the whole {@code clientinfo} map for every member.
 *
 * <p>Avatar debugging needs the raw fields: whether a member really has
 * {@code client_flag_avatar}, and whether the UID we hold matches what the
 * server reports. Everything else here is guessing.
 */
public final class ClientFieldProbe {
    private static final Executor DIRECT = Runnable::run;

    public static void main(String[] args) throws Exception {
        String host = env("TS3_HOST", "127.0.0.1");
        int port = Integer.parseInt(env("TS3_PORT", "9987"));
        Ts3Session session = new Ts3Session(DIRECT, new VoiceEngine(null));
        session.connect(new Ts3Config(host, port, "[Android] field-probe", "", "", "",
                Ts3Identity.generate(8)));
        Thread.sleep(2500);
        List<MemberInfo> members = session.getMembers();
        System.out.println("MEMBERS=" + members.size());
        for (MemberInfo member : members) {
            System.out.println("=== " + member.nickname + " id=" + member.id
                    + " uid=" + member.uniqueId);
            try {
                Command command = new SingleCommand("clientinfo", ProtocolRole.CLIENT);
                command.add(new CommandSingleParameter("clid", Integer.toString(member.id)));
                for (SingleCommand row : session.rawCommand(command)) {
                    Map<String, String> sorted = new TreeMap<>(row.toMap());
                    for (Map.Entry<String, String> entry : sorted.entrySet()) {
                        System.out.println("    " + entry.getKey() + " = " + entry.getValue());
                    }
                }
            } catch (Throwable error) {
                System.out.println("    CLIENTINFO FAILED " + error);
            }
        }
        session.disconnect();
        System.exit(0);
    }

    private static String env(String key, String fallback) {
        String value = System.getenv(key);
        return value == null || value.isEmpty() ? fallback : value;
    }
}
