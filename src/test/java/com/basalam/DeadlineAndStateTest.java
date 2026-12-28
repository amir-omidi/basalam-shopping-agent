package com.basalam;

import com.basalam.agent.AgentSession;
import com.basalam.agent.AgentState;
import com.basalam.agent.Deadline;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeadlineAndStateTest {
    @Test
    void deadlineExcludesUserWaitTime() {
        AtomicLong nanos = new AtomicLong(0);
        Deadline deadline = new Deadline(45_000, 90_000, nanos::get);
        deadline.resume();
        nanos.addAndGet(10_000_000_000L); // 10s
        assertEquals(10_000, deadline.elapsedMs());
        deadline.pause();
        nanos.addAndGet(500_000_000_000L); // 500s waiting for user
        assertEquals(10_000, deadline.elapsedMs());
        assertFalse(deadline.softExpired());
        deadline.resume();
        nanos.addAndGet(35_000_000_000L); // 35s more => 45s
        assertTrue(deadline.softExpired());
        assertFalse(deadline.hardExpired());
        nanos.addAndGet(45_000_000_000L); // 90s total
        assertTrue(deadline.hardExpired());
    }

    @Test
    void resumeIsIdempotent() {
        AtomicLong nanos = new AtomicLong(0);
        Deadline deadline = new Deadline(1000, 2000, nanos::get);
        deadline.resume();
        nanos.addAndGet(500_000_000L);
        deadline.resume();
        nanos.addAndGet(500_000_000L);
        assertEquals(1000, deadline.elapsedMs());
        assertTrue(deadline.softExpired());
    }

    @Test
    void stateMachineAllowsDocumentedFlow() {
        AgentState[] flow = {
                AgentState.UNDERSTAND, AgentState.SEARCH_LOOP, AgentState.PRESENT,
                AgentState.SELECTED, AgentState.CHECKOUT, AgentState.CONFIRM_PAYMENT,
                AgentState.PAY, AgentState.VERIFY, AgentState.DONE
        };
        for (int i = 0; i < flow.length - 1; i++) {
            assertTrue(flow[i].canTransitionTo(flow[i + 1]), flow[i] + " -> " + flow[i + 1]);
        }
    }

    @Test
    void stateMachineRejectsSkippingSteps() {
        assertFalse(AgentState.PRESENT.canTransitionTo(AgentState.CHECKOUT));
        assertFalse(AgentState.CONFIRM_PAYMENT.canTransitionTo(AgentState.DONE));
        assertFalse(AgentState.DONE.canTransitionTo(AgentState.FAILED));
        assertFalse(AgentState.UNDERSTAND.canTransitionTo(AgentState.PAY));
        assertTrue(AgentState.SEARCH_LOOP.canTransitionTo(AgentState.FAILED));
    }

    @Test
    void sessionThrowsOnInvalidTransition() {
        AgentSession session = new AgentSession();
        session.transitionTo(AgentState.SEARCH_LOOP);
        session.transitionTo(AgentState.PRESENT);
        assertThrows(IllegalStateException.class, () -> session.transitionTo(AgentState.PAY));
        assertEquals(AgentState.PRESENT, session.state);
    }
}
