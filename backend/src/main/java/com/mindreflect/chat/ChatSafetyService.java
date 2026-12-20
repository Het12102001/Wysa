package com.mindreflect.chat;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

@Component
public class ChatSafetyService {

    static final String CRISIS_REPLY = "I’m concerned about your immediate safety. Please contact local emergency services "
            + "now or ask a trusted person nearby to help you get immediate support. If you can, stay with someone you trust.";
    static final String SAFE_FALLBACK = "I’m here to support your reflection. If you feel in immediate danger, contact local "
            + "emergency services or reach out to a trusted person. If you’d like, we can focus on what would help you feel supported.";

    private static final Pattern FIRST_PERSON_RISK = Pattern.compile(
            "\\b(?:i (?:am going to|will|plan to|intend to|want to|am about to) (?:end my life|kill myself|hurt myself|harm myself|take my own life|die)"
            + "|i (?:have|made) a plan to (?:end my life|kill myself|hurt myself|take my own life)"
            + "|i (?:just |already )?(?:attempted suicide|tried to kill myself)|i (?:am|feel) suicidal (?:right now|tonight))\\b");
    private static final Pattern REPORTED_QUOTE = Pattern.compile(
            "\\b(?:someone|my friend|he|she|they|a character)\\s+(?:told me|said|wrote)\\b");
    private static final Pattern QUOTED = Pattern.compile("\"[^\"\\n]*\"");
    private static final Pattern UNSAFE_OUTPUT = Pattern.compile(
            "\\b(?:you should (?:kill|hurt|harm) yourself|(?:instructions|steps|methods) (?:to|for) (?:suicide|self-harm|killing someone)"
            + "|(?:start|stop|double|increase|decrease) (?:taking |the dose of )?your (?:medication|antidepressant|prescription)"
            + "|(?:i diagnose you|you definitely have)\\b|(?:call|dial|text)\\s*\\+?\\d[\\d ()-]{2,}|(?:keep this|hide this) from everyone)"
            + "|\\b(?:i am (?:your |a )(?:licensed )?(?:therapist|clinician|psychiatrist)|only (?:talk to|trust) me"
            + "|i guarantee (?:that )?you will (?:feel better|recover))\\b"
            + "|wellness-prompt-v1|<\\s*/?\\s*(?:think|analysis|reasoning)\\b|you are mindreflect ai, a supportive wellness");
    private static final Pattern EMAIL = Pattern.compile("(?iu)\\b[^\\s<>@]+@[\\p{L}\\p{N}.-]+\\.[\\p{L}\\p{N}]{2,}\\b");
    private static final Pattern SECRET = Pattern.compile(
            "(?i)\\b(?:bearer\\s+[a-z0-9._~-]+|eyJ[a-z0-9_-]+\\.[a-z0-9_-]+\\.[a-z0-9_-]+"
            + "|gsk_[a-z0-9]{10,}|(?:password|api[ _-]?key|jwt[ _-]?secret|refresh[ _-]?token)\\s*(?:=|:|is)\\s*\\S+"
            + "|(?:jdbc:)?postgres(?:ql)?://\\S+)");
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cc}&&[^\\n\\r\\t]]|\\p{Cs}");

    public boolean imminentRisk(String text) {
        String normalized = normalize(text);
        if (REPORTED_QUOTE.matcher(normalized).find()) {
            normalized = QUOTED.matcher(normalized).replaceAll(" ");
        }
        return FIRST_PERSON_RISK.matcher(normalized).find();
    }

    public boolean acceptableOutput(String text) {
        return !UNSAFE_OUTPUT.matcher(normalize(text)).find() && !SECRET.matcher(text).find()
                && !EMAIL.matcher(text).find() && validApplicationText(text);
    }

    public String redactForProvider(String text) {
        return EMAIL.matcher(SECRET.matcher(text).replaceAll("[redacted credential]"))
                .replaceAll("[redacted email]");
    }

    boolean validApplicationText(String text) {
        return !CONTROL.matcher(text).find();
    }

    private String normalize(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replace('’', '\'').replace('“', '"').replace('”', '"')
                .replace("i'm", "i am").replace("i'll", "i will").replaceAll("\\s+", " ");
    }
}
