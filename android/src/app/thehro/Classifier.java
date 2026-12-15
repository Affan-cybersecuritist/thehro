package app.thehro;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** The small naive Bayes text model from the web prototype (js/classifier.js), trained on the phone. */
public final class Classifier {
  private static final Set<String> STOP = new HashSet<>(Arrays.asList((
      "a an the to of in on at for from by with and or is are was be been will would can could " +
      "you your yours i me my we our us he she it they them this that these those it is am do does did not no " +
      "has have had there here then than so if as but all any into out up just now today hi dear sir madam " +
      "hai hain ka ki ke ko se par aap aapka aapke mein mat " +
      "ungal unga naan neenga illai").split(" ")));

  public static List<String> tokenize(String text) {
    String t = (text == null ? "" : text).toLowerCase(Locale.ROOT)
        .replaceAll("rs\\.?\\s?[\\d,]+", " amountx ")
        .replaceAll("\\d+", " numx ");
    List<String> words = new ArrayList<>();
    for (String w : t.split("[^a-z\\u0900-\\u097F\\u0B80-\\u0BFF]+")) {
      if (w.length() > 1 && !STOP.contains(w)) words.add(w);
    }
    List<String> out = new ArrayList<>(words);
    for (int i = 0; i < words.size() - 1; i++) out.add(words.get(i) + "_" + words.get(i + 1));
    return out;
  }

  private final Map<String, Integer> sFreq = new HashMap<>(), nFreq = new HashMap<>();
  private int sTotal, nTotal, vocab;
  private final double prior;

  public Classifier(List<String> scam, List<String> normal) {
    sTotal = count(scam, sFreq);
    nTotal = count(normal, nFreq);
    Set<String> v = new HashSet<>(sFreq.keySet()); v.addAll(nFreq.keySet());
    vocab = v.size();
    prior = Math.log((double) scam.size() / normal.size());
  }

  private static int count(List<String> docs, Map<String, Integer> freq) {
    int total = 0;
    for (String d : docs) for (String t : new LinkedHashSet<>(tokenize(d))) {
      Integer prev = freq.get(t);
      freq.put(t, prev == null ? 1 : prev + 1);
      total++;
    }
    return total;
  }

  public static final class Prediction { public double probability; public List<String> top = new ArrayList<>(); }

  public Prediction predict(String text) {
    double logOdds = prior;
    final Map<String, Double> weights = new HashMap<>();
    for (String t : new LinkedHashSet<>(tokenize(text))) {
      Integer s = sFreq.get(t), n = nFreq.get(t);
      if (s == null && n == null) continue;
      double ps = ((s == null ? 0 : s) + 1.0) / (sTotal + vocab);
      double pn = ((n == null ? 0 : n) + 1.0) / (nTotal + vocab);
      double w = Math.log(ps / pn);
      logOdds += w;
      weights.put(t, w);
    }
    Prediction p = new Prediction();
    p.probability = 1 / (1 + Math.exp(-logOdds));
    List<String> keys = new ArrayList<>();
    for (Map.Entry<String, Double> e : weights.entrySet()) {
      if (e.getValue() > 0.6 && !e.getKey().contains("_") && !e.getKey().endsWith("x")) keys.add(e.getKey());
    }
    Collections.sort(keys, new java.util.Comparator<String>() {
      @Override public int compare(String a, String b) { return Double.compare(weights.get(b), weights.get(a)); }
    });
    p.top = keys.subList(0, Math.min(5, keys.size()));
    return p;
  }
}
