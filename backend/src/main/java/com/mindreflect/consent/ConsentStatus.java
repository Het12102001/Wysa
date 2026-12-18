package com.mindreflect.consent;

import java.util.Map;

public record ConsentStatus(String policyVersion, Map<ConsentType, Decision> consents) {
    public record Decision(boolean granted, boolean currentVersionAccepted) {
    }
}
