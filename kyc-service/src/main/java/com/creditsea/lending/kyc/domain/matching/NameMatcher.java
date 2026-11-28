package com.creditsea.lending.kyc.domain.matching;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Fuzzy comparison of a customer's name with the name on a KYC record, scored 0..1.
 *
 * <p>Indian names in registries differ from self-declared ones in predictable ways, which this
 * handles explicitly:
 * <ul>
 *     <li>case, accents, punctuation and spacing: normalised away</li>
 *     <li>honorifics (Mr, Mrs, Shri, Smt, Dr, Kumari): removed</li>
 *     <li>word order ("VERMA RAHUL KUMAR"): tokens are matched as a set</li>
 *     <li>initials ("R K VERMA"): an initial matches a word starting with that letter</li>
 *     <li>omitted middle names ("RAHUL VERMA"): small penalty, not a failure</li>
 *     <li>spelling variants ("VARMA"/"VERMA"): Jaro-Winkler similarity per token</li>
 * </ul>
 * The score is token-based only. A whole-string similarity was tried and dropped: it rated
 * "RAHUL KUMAR VERMA" against "ROHIT KUMAR SHARMA" at 0.87 because the strings share a prefix.
 */
public final class NameMatcher {

    public static final String ALGORITHM = "JARO_WINKLER_TOKEN_SET_V1";

    private static final Set<String> HONORIFICS = Set.of("MR", "MRS", "MS", "MISS", "DR", "SHRI", "SRI", "SMT",
            "KUMARI", "KU", "MASTER", "LATE");
    private static final double INITIAL_MATCH = 0.90;

    private NameMatcher() {
    }

    public static BigDecimal score(String customerName, String registryName) {
        List<String> a = tokens(customerName);
        List<String> b = tokens(registryName);
        if (a.isEmpty() || b.isEmpty()) {
            return BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        }
        return BigDecimal.valueOf(tokenSetScore(a, b)).setScale(4, RoundingMode.HALF_UP);
    }

    static List<String> tokens(String name) {
        if (name == null) {
            return List.of();
        }
        String ascii = Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        String cleaned = ascii.toUpperCase(Locale.ROOT).replaceAll("[^A-Z ]", " ").trim();
        List<String> tokens = new ArrayList<>();
        for (String token : cleaned.split("\\s+")) {
            if (!token.isEmpty() && !HONORIFICS.contains(token)) {
                tokens.add(token);
            }
        }
        return tokens;
    }

    /**
     * Each token of the shorter name is paired with its best match in the longer one; the mean of
     * those similarities is then scaled by coverage, so a missing middle name costs a few points.
     */
    static double tokenSetScore(List<String> a, List<String> b) {
        List<String> shorter = a.size() <= b.size() ? a : b;
        List<String> longer = a.size() <= b.size() ? b : a;
        List<String> available = new ArrayList<>(longer);
        double total = 0;
        for (String token : shorter) {
            double best = 0;
            int bestIndex = -1;
            for (int i = 0; i < available.size(); i++) {
                double similarity = tokenSimilarity(token, available.get(i));
                if (similarity > best) {
                    best = similarity;
                    bestIndex = i;
                }
            }
            if (bestIndex >= 0) {
                available.remove(bestIndex);
            }
            total += best;
        }
        double mean = total / shorter.size();
        double coverage = (double) shorter.size() / longer.size();
        return mean * (0.9 + 0.1 * coverage);
    }

    static double tokenSimilarity(String x, String y) {
        if (x.equals(y)) {
            return 1.0;
        }
        if ((x.length() == 1 && y.startsWith(x)) || (y.length() == 1 && x.startsWith(y))) {
            return INITIAL_MATCH;
        }
        if (x.length() == 1 || y.length() == 1) {
            return 0.0;
        }
        return jaroWinkler(x, y);
    }

    /** Standard Jaro-Winkler similarity (prefix scale 0.1, up to 4 characters). */
    static double jaroWinkler(String s1, String s2) {
        if (s1.equals(s2)) {
            return 1.0;
        }
        int len1 = s1.length();
        int len2 = s2.length();
        if (len1 == 0 || len2 == 0) {
            return 0.0;
        }
        int window = Math.max(0, Math.max(len1, len2) / 2 - 1);
        boolean[] matched1 = new boolean[len1];
        boolean[] matched2 = new boolean[len2];
        int matches = 0;
        for (int i = 0; i < len1; i++) {
            int from = Math.max(0, i - window);
            int to = Math.min(i + window + 1, len2);
            for (int j = from; j < to; j++) {
                if (!matched2[j] && s1.charAt(i) == s2.charAt(j)) {
                    matched1[i] = true;
                    matched2[j] = true;
                    matches++;
                    break;
                }
            }
        }
        if (matches == 0) {
            return 0.0;
        }
        int transpositions = 0;
        int k = 0;
        for (int i = 0; i < len1; i++) {
            if (matched1[i]) {
                while (!matched2[k]) {
                    k++;
                }
                if (s1.charAt(i) != s2.charAt(k)) {
                    transpositions++;
                }
                k++;
            }
        }
        double m = matches;
        double jaro = (m / len1 + m / len2 + (m - transpositions / 2.0) / m) / 3.0;
        int prefix = 0;
        for (int i = 0; i < Math.min(4, Math.min(len1, len2)) && s1.charAt(i) == s2.charAt(i); i++) {
            prefix++;
        }
        return jaro + prefix * 0.1 * (1 - jaro);
    }
}
