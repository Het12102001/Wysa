package com.mindreflect.reports;

import java.util.List;

record WeeklyNarrative(String overview, Details details) {
    record Details(List<String> reflections, List<Suggestion> suggestions, String question) { }
    record Suggestion(String title, String description) { }
    @Override public String toString() { return "WeeklyNarrative[redacted]"; }
}
