package io.github.atharva009.turnstile.lifecycle;

import java.util.ArrayList;
import java.util.List;

/**
 * Test-only replay of one purchase's events through {@link Lifecycle#decide},
 * with the hold and re-evaluation semantics of scripts/lifecycle/simulate.py:
 * an event whose pair is in the table is delivered (advance or noop), otherwise
 * it is held; after every advance, held events are re-evaluated oldest first,
 * repeatedly, until none of them has a row in the current state. The real
 * re-evaluation belongs to the queue, which is not built yet.
 */
final class LifecycleReplay {

    record Event(int arrival, String type) {
    }

    record Delivery(int arrival, String stateBefore, String type, String stateAfter, String kind, boolean released) {
    }

    record Result(String finalState, List<Event> held, List<Delivery> deliveries) {
    }

    private LifecycleReplay() {
    }

    static Result replay(Lifecycle lifecycle, List<Event> events) {
        String[] state = {lifecycle.initialState()};
        List<Event> held = new ArrayList<>();
        List<Delivery> deliveries = new ArrayList<>();
        for (Event ev : events) {
            Decision d = lifecycle.decide(state[0], ev.type());
            if (d instanceof Decision.Hold) {
                held.add(ev);
                continue;
            }
            if (deliver(ev, d, state, deliveries, false)) {
                drain(lifecycle, state, held, deliveries);
            }
        }
        return new Result(state[0], List.copyOf(held), List.copyOf(deliveries));
    }

    private static void drain(Lifecycle lifecycle, String[] state, List<Event> held, List<Delivery> deliveries) {
        while (true) {
            Event ready = null;
            Decision readyDecision = null;
            for (Event h : held) {
                Decision d = lifecycle.decide(state[0], h.type());
                if (!(d instanceof Decision.Hold)) {
                    ready = h;
                    readyDecision = d;
                    break;
                }
            }
            if (ready == null) {
                return;
            }
            held.remove(ready);
            deliver(ready, readyDecision, state, deliveries, true);
        }
    }

    /** Records the delivery; returns true when it was an advance. */
    private static boolean deliver(Event ev, Decision d, String[] state, List<Delivery> deliveries, boolean released) {
        String before = state[0];
        if (d instanceof Decision.Advance advance) {
            state[0] = advance.nextState();
            deliveries.add(new Delivery(ev.arrival(), before, ev.type(), advance.nextState(), TransitionRow.ADVANCE, released));
            return true;
        }
        deliveries.add(new Delivery(ev.arrival(), before, ev.type(), before, TransitionRow.NOOP, released));
        return false;
    }
}
