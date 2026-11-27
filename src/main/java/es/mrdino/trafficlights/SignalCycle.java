package es.mrdino.trafficlights;

import static es.mrdino.trafficlights.TrafficModel.*;

import java.util.HashSet;
import java.util.Set;

final class SignalCycle {
    record Face(Aspect aspect, boolean pulse, int seconds) {
        static final Face DARK = new Face(Aspect.DARK, false, -1);
    }

    private final Set<String> calls = new HashSet<>();
    private int stage;
    private long started;
    private String activeDemand;
    private boolean poweredFault;

    SignalCycle(long tick) {
        reset(tick);
    }

    void reset(long tick) {
        stage = -1;
        started = tick;
        activeDemand = null;
    }

    void restart(Plan plan, long tick) {
        if (activeDemand != null) calls.add(activeDemand);
        calls.removeIf(group -> !hasDemand(plan, group));
        reset(tick);
    }

    void clearCalls() {
        calls.clear();
    }

    boolean call(Plan plan, String group) {
        return hasDemand(plan, group) && calls.add(group);
    }

    private static boolean hasDemand(Plan plan, String group) {
        return plan.stages().stream().anyMatch(candidate -> group.equals(candidate.demand()));
    }

    void powerFault(boolean powered, long tick) {
        if (powered == poweredFault) return;
        poweredFault = powered;
        reset(tick);
    }

    Mode mode(Box box) {
        return box.mode() == Mode.AUTO && box.plan().redstoneFault() && poweredFault ? Mode.FAULT : box.mode();
    }

    void advance(Box box, Plan plan, long tick) {
        if (mode(box) != Mode.AUTO) return;
        var stages = plan.stages();
        if (stage < 0 && tick - started < 20) return;
        if (stage >= 0 && tick - started < stages.get(stage).ticks()) return;

        int next = (stage + 1) % stages.size();
        while (true) {
            String required = stages.get(next).demand();
            if (required == null || required.isEmpty()) {
                activeDemand = null;
                break;
            }
            if (required.equals(activeDemand) || calls.remove(required)) {
                activeDemand = required;
                break;
            }
            next = (next + 1) % stages.size();
        }
        stage = next;
        started = tick;
    }

    int stage() {
        return stage;
    }

    int secondsRemaining(Plan plan, long tick) {
        if (stage < 0) return -1;
        long remaining = Math.max(0L, plan.stages().get(stage).ticks() - (tick - started));
        return (int) ((remaining + 19L) / 20L);
    }

    boolean isPendingCall(String group) { return calls.contains(group); }

    Face face(Box box, Plan plan, Head head, String group, long tick, Face previous) {
        Mode mode = mode(box);
        boolean pulse = ((tick - started) / Math.round(plan.flashSeconds() * 20)) % 2 == 0;
        Aspect aspect = switch (mode) {
            case OFF -> Aspect.DARK;
            case ALL_RED -> Aspect.RED;
            case MAINTENANCE -> plan.maintenance();
            case FAULT -> plan.fault();
            case AUTO -> stage < 0 || group == null ? Aspect.RED : plan.stages().get(stage).groups().getOrDefault(group, Aspect.RED);
        };
        if (head.kind().pedestrian() && mode != Mode.AUTO && aspect == Aspect.FLASH_AMBER) aspect = Aspect.DARK;
        int seconds = -1;
        if (head.kind() == Kind.COUNTDOWN && mode == Mode.AUTO && stage >= 0
            && (aspect == Aspect.WALK || aspect == Aspect.GREEN || aspect == Aspect.FLASH_STOP)) {
            long remaining = plan.stages().get(stage).ticks() - (tick - started);
            for (int i = stage + 1; i < plan.stages().size(); i++) {
                Stage following = plan.stages().get(i);
                Aspect next = following.groups().getOrDefault(group, Aspect.RED);
                if (following.demand() != null && !following.demand().isEmpty() && !following.demand().equals(activeDemand)) break;
                if (next != Aspect.WALK && next != Aspect.GREEN && next != Aspect.FLASH_STOP) break;
                remaining += following.ticks();
            }
            seconds = (int) Math.ceil(Math.max(0, remaining) / 20.0);
        }
        if (previous != null && previous.aspect() == aspect && previous.pulse() == pulse
            && previous.seconds() == seconds) return previous;
        return new Face(aspect, pulse, seconds);
    }
}
