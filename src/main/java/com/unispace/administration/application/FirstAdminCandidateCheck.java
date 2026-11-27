package com.unispace.administration.application;

import java.math.BigInteger;

public interface FirstAdminCandidateCheck {
    /** Check current B3 state and completed enrollment evidence in the transaction holding the user's lock. */
    boolean eligible(BigInteger userId, BigInteger sessionId, String normalizedUniversityEmail);
}
