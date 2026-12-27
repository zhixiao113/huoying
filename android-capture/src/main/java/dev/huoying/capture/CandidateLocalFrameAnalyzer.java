package dev.huoying.capture;

import dev.huoying.recognition.FrameObservation;
import dev.huoying.recognition.OfflineRecognitionProfile;

import java.util.Objects;

/** Combines low-confidence visual candidates for diagnostic use only. */
public final class CandidateLocalFrameAnalyzer implements LocalFrameAnalyzer {
    public static final String MODE = "EXPERIMENTAL_FUSED_CANDIDATE";

    private final CandidateSubstitutionAnalyzer substitutionAnalyzer;
    private final CandidateChakraAnalyzer chakraAnalyzer;
    private volatile CandidateSubstitutionAnalyzer.Evidence lastEvidence =
            new CandidateSubstitutionAnalyzer.Evidence(false, false, 0, Double.NaN, Double.NaN, 0);

    public CandidateLocalFrameAnalyzer() {
        this(new CandidateSubstitutionAnalyzer(), new CandidateChakraAnalyzer());
    }

    public CandidateLocalFrameAnalyzer(CandidateSubstitutionAnalyzer substitutionAnalyzer,
                                       CandidateChakraAnalyzer chakraAnalyzer) {
        this.substitutionAnalyzer = Objects.requireNonNull(substitutionAnalyzer, "substitutionAnalyzer");
        this.chakraAnalyzer = Objects.requireNonNull(chakraAnalyzer, "chakraAnalyzer");
    }

    @Override
    public StructuredObservation analyze(CapturedFrame frame, long round, OfflineRecognitionProfile profile) {
        Objects.requireNonNull(frame, "frame");
        Objects.requireNonNull(profile, "profile");
        if (round < 1) throw new IllegalArgumentException("round must be positive");
        CandidateSubstitutionAnalyzer.Evidence evidence = substitutionAnalyzer.analyze(frame);
        lastEvidence = evidence;
        var chakra = chakraAnalyzer.analyze(frame, round);
        return new StructuredObservation(
                new FrameObservation(round, frame.capturedAtMs(), "", 0,
                        evidence.candidate() ? evidence.confidence() : 0),
                chakra);
    }

    public CandidateSubstitutionAnalyzer.Evidence lastEvidence() {
        return lastEvidence;
    }
}
