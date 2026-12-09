package lostmanager.util;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.util.HashSet;
import java.util.Set;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Utility to fetch a list of filtered IDs from GitHub (filtered_ids.json).
 * Structure expected: {"filtered": [int, int, ...]}
 */
public class FilteredIdsCache {

  private static final String FILTERED_URL = "https://raw.githubusercontent.com/LOST-Family/lostmanager2/main/filtered_ids.json";

  private static JSONArray fetchFilteredArray() {
    try {
      URL url = URI.create(FILTERED_URL).toURL();
      HttpURLConnection conn = (HttpURLConnection) url.openConnection();
      conn.setRequestMethod("GET");
      conn.setConnectTimeout(10000);
      conn.setReadTimeout(10000);

      int responseCode = conn.getResponseCode();
      if (responseCode != 200) {
        System.err.println("Failed to fetch filtered_ids.json: HTTP " + responseCode);
        return null;
      }

      StringBuilder sb = new StringBuilder();
      try (BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream()))) {
        String line;
        while ((line = reader.readLine()) != null) {
          sb.append(line);
        }
      }

      JSONObject root = new JSONObject(sb.toString());
      if (root.has("filtered")) {
        return root.getJSONArray("filtered");
      }
      return null;
    } catch (Exception e) {
      System.err.println("Error fetching filtered_ids.json: " + e.getMessage());
      return null;
    }
  }

  /** Wie {@link ImageMapCache}: zehn Minuten im Speicher. */
  static final long CACHE_TTL_MILLIS = 10 * 60 * 1000L;
  /** Nach einem Fehlschlag erst nach 30 s wieder laden, nicht bei jedem Aufruf. */
  static final long FEHLER_PAUSE_MILLIS = 30 * 1000L;

  static java.util.function.Supplier<JSONArray> lader = FilteredIdsCache::fetchFilteredArray;
  static java.util.function.LongSupplier uhr = System::currentTimeMillis;

  private static Set<Integer> cachedSet;
  private static long naechsterVersuch;

  /**
   * Review 09.12.2026: vorher lud JEDER Aufruf die Datei frisch von GitHub –
   * {@code /stats missing} prüft jede Image-Map-ID einzeln, das waren hunderte
   * Downloads je Befehl. Bei einer Drosselung kam eine leere Menge zurück, und
   * gefilterte IDs standen still als „fehlend“ da. Jetzt: Zwischenspeicher, und
   * nach einem Fehlschlag gilt der letzte gute Stand weiter.
   */
  public static synchronized Set<Integer> getFilteredSet() {
    long jetzt = uhr.getAsLong();
    if (cachedSet != null && jetzt < naechsterVersuch) {
      return cachedSet;
    }
    if (cachedSet == null && jetzt < naechsterVersuch) {
      return Set.of();
    }
    JSONArray arr = lader.get();
    if (arr == null) {
      naechsterVersuch = jetzt + FEHLER_PAUSE_MILLIS;
      return cachedSet != null ? cachedSet : Set.of();
    }
    Set<Integer> set = new HashSet<>();
    for (int i = 0; i < arr.length(); i++) {
      try {
        set.add(arr.getInt(i));
      } catch (Exception e) {
        // ignore non-int entries
      }
    }
    cachedSet = java.util.Collections.unmodifiableSet(set);
    naechsterVersuch = jetzt + CACHE_TTL_MILLIS;
    return cachedSet;
  }

  /** Nur für Tests. */
  static synchronized void zuruecksetzen() {
    cachedSet = null;
    naechsterVersuch = 0;
  }

  /**
   * Check if a given dataId is filtered. Tries to parse an integer from the
   * dataId string and checks membership.
   */
  public static boolean isFiltered(String dataId) {
    if (dataId == null) return false;
    try {
      int id = Integer.parseInt(dataId);
      Set<Integer> s = getFilteredSet();
      return s.contains(id);
    } catch (NumberFormatException e) {
      // try to extract digits
      String digits = dataId.replaceAll("\\D+", "");
      if (digits.isEmpty()) return false;
      try {
        int id = Integer.parseInt(digits);
        Set<Integer> s = getFilteredSet();
        return s.contains(id);
      } catch (Exception ex) {
        return false;
      }
    }
  }

}
