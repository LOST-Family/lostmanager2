package lostmanager.commands.coc.util.jsonutils;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.json.JSONArray;
import org.json.JSONObject;

import lostmanager.util.F2PCheckJsonCache;
import lostmanager.util.ImageMapCache;

public class F2PCheckAlgorithm {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    /**
     * Regelgruppen in f2pcheck.json. "ClanConditions" ist genauso aufgebaut wie
     * "Conditions", steht aber getrennt: Ein älteres Jar kennt NurClans/Bis nicht
     * und würde solche Regeln in "Conditions" auf alle Spieler anwenden.
     */
    private static final List<String> REGELGRUPPEN = List.of("Conditions", "ClanConditions");

    /**
     * Wofür geprüft wird: Tag des bei LOST eingetragenen Clans (null = keiner) und
     * das heutige Datum in Europe/Berlin.
     */
    private record Umfeld(String clanTag, LocalDate heute) {
    }

    public static class CheckResult {
        private final boolean isF2P;
        private final List<String> reasons;
        /** Eigene Überschrift statt „ist NICHT F2P“; null = normale Überschrift. */
        private String ergebnis;

        public CheckResult(boolean isF2P, List<String> reasons) {
            this.isF2P = isF2P;
            this.reasons = reasons != null ? reasons : new ArrayList<>();
        }

        public CheckResult(boolean isF2P, String reason) {
            this.isF2P = isF2P;
            this.reasons = new ArrayList<>();
            if (reason != null && !reason.isEmpty()) {
                this.reasons.add(reason);
            }
        }

        public boolean isF2P() {
            return isF2P;
        }

        public String getReason() {
            return String.join("\n", reasons);
        }

        public List<String> getReasons() {
            return reasons;
        }

        /**
         * Text aus dem Gruppenfeld "Ergebnis", wenn ausschließlich Gruppen mit
         * demselben Ergebnis anschlagen; sonst null (dann gilt „NICHT F2P“).
         */
        public String getErgebnis() {
            return ergebnis;
        }
    }

    /**
     * Checks if a player is F2P based on their data using default rules from cache.
     * 
     * @param playerData Map of Item ID -> Count
     * @param clanTag    Tag des bei LOST eingetragenen Clans (DB) oder null
     * @return CheckResult containing success status and failure reason if any
     */
    public static CheckResult check(Map<String, Integer> playerData, String clanTag) {
        JSONObject rules = F2PCheckJsonCache.getFullMap();
        return check(rules, playerData, clanTag, Clock.system(BERLIN));
    }

    /**
     * Checks if a player is F2P based on their data and provided rules.
     * 
     * @param rules      The JSONObject containing the rules
     * @param playerData Map of Item ID -> Count
     * @param clanTag    Tag des bei LOST eingetragenen Clans (DB) oder null
     * @param uhr        Uhr für das Feld "Bis" (im Test einspeisbar)
     * @return CheckResult containing success status and failure reason if any
     */
    static CheckResult check(JSONObject rules, Map<String, Integer> playerData, String clanTag, Clock uhr) {
        System.out.println("DEBUG: Starting F2P check with " + playerData.size() + " items.");
        if (rules == null) {
            return new CheckResult(false, "Internal Error: Could not load F2P rules.");
        }

        Umfeld umfeld = new Umfeld(clanTag, LocalDate.now(uhr.withZone(BERLIN)));
        List<String> allReasons = new ArrayList<>();
        boolean isF2P = true;
        // Ergebnis je Verstoß, "" = keins angegeben
        Set<String> ergebnisse = new HashSet<>();

        // 1. Check StrictForbidden
        if (rules.has("StrictForbidden")) {
            JSONArray strictForbidden = rules.getJSONArray("StrictForbidden");
            for (int i = 0; i < strictForbidden.length(); i++) {
                String forbiddenId = String.valueOf(strictForbidden.get(i));
                if (playerData.containsKey(forbiddenId) && playerData.get(forbiddenId) > 0) {
                    String itemName = getItemName(forbiddenId);
                    allReasons.add("Besitzt streng verbotenes Item: " + itemName);
                    ergebnisse.add("");
                    isF2P = false;
                }
            }
        }

        // 2. Check Conditions
        for (String regelgruppe : REGELGRUPPEN) {
            if (!rules.has(regelgruppe))
                continue;
            JSONArray conditions = rules.getJSONArray(regelgruppe);
            for (int i = 0; i < conditions.length(); i++) {
                JSONObject condition = conditions.getJSONObject(i);
                CheckResult result = evaluateGroup(condition, playerData, umfeld);
                if (!result.isF2P()) {
                    allReasons.addAll(result.getReasons());
                    ergebnisse.add(condition.optString("Ergebnis", "").trim());
                    isF2P = false;
                }
            }
        }

        CheckResult gesamt = new CheckResult(isF2P, allReasons);
        if (ergebnisse.size() == 1 && !ergebnisse.contains("")) {
            gesamt.ergebnis = ergebnisse.iterator().next();
        }
        return gesamt;
    }

    private static CheckResult evaluateGroup(JSONObject group, Map<String, Integer> playerData, Umfeld umfeld) {
        boolean isStrict = group.has("CasesStrict");
        String key = isStrict ? "CasesStrict" : "Cases";

        if (!group.has(key)) {
            return new CheckResult(true, (List<String>) null);
        }

        Object val = group.get(key);
        String groupName = null;
        if (group.has("name")) {
            groupName = group.getString("name");
        }
        JSONArray cases = null;

        if (val instanceof JSONObject) {
            JSONObject valObj = (JSONObject) val;
            return evaluateGroup(valObj, playerData, umfeld);
        } else if (val instanceof JSONArray) {
            cases = (JSONArray) val;
        } else {
            return new CheckResult(true, (List<String>) null);
        }

        String logName = (groupName != null ? groupName : key);
        System.out.println("DEBUG: Evaluating Group (" + logName + ")");

        int trueCases = 0;
        List<String> reasons = new ArrayList<>();

        for (int i = 0; i < cases.length(); i++) {
            JSONObject caseObj = cases.getJSONObject(i);
            System.out.println("DEBUG: Processing Case index " + i + " in " + logName);
            CheckResult caseResult = evaluateCase(caseObj, playerData, umfeld);

            if (!caseResult.isF2P()) {
                trueCases++;
                reasons.addAll(caseResult.getReasons());
            }
        }

        boolean groupIsFlagged;
        if (isStrict) {
            // Strict: True if >= 1
            groupIsFlagged = trueCases >= 1;
        } else {
            // Normal: True if >= 2
            groupIsFlagged = trueCases >= 2;
        }

        if (groupIsFlagged) {
            System.out
                    .println("DEBUG: Group FLAGGED (Failed F2P check). Strict=" + isStrict + " TrueCases=" + trueCases);
            String label = (groupName != null && !groupName.isEmpty()) ? groupName : (isStrict ? "Strict" : "Normal");
            String combinedReason = "Verstoß gegen Regelgruppe (" + label + "): " + String.join(", ", reasons);
            return new CheckResult(false, combinedReason);
        }

        System.out.println("DEBUG: Group PASSED (Safe). Strict=" + isStrict + " TrueCases=" + trueCases);
        return new CheckResult(true, (List<String>) null);
    }

    // Returns CheckResult(false, reason) if FLAGGED, or CheckResult(true, null) if
    // SAFE
    private static CheckResult evaluateCase(JSONObject caseObj, Map<String, Integer> playerData, Umfeld umfeld) {
        String debugName = caseObj.optString("name", "Unknown Case");
        System.out.println("DEBUG: Start Case: " + debugName);
        if (!caseObj.has("IfMoreThan"))
            return new CheckResult(true, (List<String>) null); // Safe

        if (!giltFuer(caseObj, umfeld))
            return new CheckResult(true, (List<String>) null); // Regel greift hier nicht

        Object ifMoreThanObj = caseObj.get("IfMoreThan");
        boolean conditionMet = false;

        if (ifMoreThanObj instanceof JSONArray) {
            JSONArray arr = (JSONArray) ifMoreThanObj;
            for (int i = 0; i < arr.length(); i++) {
                if (checkIfMoreThan(arr.getJSONObject(i), playerData)) {
                    conditionMet = true;
                    break;
                }
            }
        } else {
            conditionMet = checkIfMoreThan((JSONObject) ifMoreThanObj, playerData);
        }

        if (!conditionMet) {
            return new CheckResult(true, (List<String>) null); // Case is Safe
        }

        // IfMoreThan is True. Check ThenForbidden.
        if (caseObj.has("ThenForbidden")) {
            JSONObject thenForbidden = caseObj.getJSONObject("ThenForbidden");

            if (thenForbidden.isEmpty()) {
                // If effective empty and IfMoreThan met -> FLAGGED
                // We need a reason here.
                String name = regelName(caseObj);
                return new CheckResult(false, name);
            }

            CheckResult res = evaluateGroup(thenForbidden, playerData, umfeld);
            if (!res.isF2P()) {
                // Nested check failed -> FLAGGED
                // Wrap reason?
                String name = regelName(caseObj);
                return new CheckResult(false, name + " -> " + res.getReason());
            } else {
                return new CheckResult(true, (List<String>) null); // Nested check passed -> SAFE
            }
        }

        // No ThenForbidden, so it defaults to True (Flagged).
        String name = regelName(caseObj);
        return new CheckResult(false, name);
    }

    /**
     * Greift der Case für diesen Clan und dieses Datum? Ohne die optionalen Felder
     * immer. "NurClans": Liste von Clan-Tags, leer = nie. "Bis": letzter Tag
     * (yyyy-MM-dd, einschließlich). Unlesbare Angaben: Regel greift nicht.
     */
    private static boolean giltFuer(JSONObject caseObj, Umfeld umfeld) {
        if (caseObj.has("NurClans")) {
            JSONArray clans = caseObj.optJSONArray("NurClans");
            if (clans == null) {
                System.err.println("f2pcheck.json: NurClans ist keine Liste, Regel greift nicht: "
                        + caseObj.optString("name"));
                return false;
            }
            String clanTag = normalisiereTag(umfeld.clanTag());
            boolean dabei = false;
            for (int i = 0; i < clans.length(); i++) {
                if (clanTag != null && clanTag.equals(normalisiereTag(clans.optString(i)))) {
                    dabei = true;
                    break;
                }
            }
            if (!dabei)
                return false;
        }

        if (caseObj.has("Bis")) {
            try {
                return !umfeld.heute().isAfter(LocalDate.parse(caseObj.optString("Bis").trim()));
            } catch (DateTimeException e) {
                System.err.println("f2pcheck.json: Datum in Bis nicht lesbar (" + caseObj.opt("Bis")
                        + "), Regel greift nicht: " + caseObj.optString("name"));
                return false;
            }
        }
        return true;
    }

    /** Großgeschrieben und mit führendem #; null, wenn kein Tag drinsteht. */
    private static String normalisiereTag(String tag) {
        if (tag == null)
            return null;
        String t = tag.trim().toUpperCase(Locale.ROOT);
        if (t.startsWith("#"))
            t = t.substring(1).trim();
        return t.isEmpty() ? null : "#" + t;
    }

    /** Name der Regel für die Ausgabe; Clan-Regeln bekommen den von Keksi gewünschten Zusatz. */
    private static String regelName(JSONObject caseObj) {
        String name = caseObj.optString("name", "Unbekannte Regel");
        return caseObj.has("NurClans") ? name + "; F2P Projekt Zusatz Regel" : name;
    }

    private static boolean checkIfMoreThan(JSONObject ifObj, Map<String, Integer> playerData) {
        String type = ifObj.getString("type"); // "quantity" or "count"
        int allowed = ifObj.getInt("allowed");
        System.out.println("DEBUG: CheckIfMoreThan type=" + type + " allowed=" + allowed);
        JSONArray elements = ifObj.getJSONArray("elements");

        int userValue = 0;

        Set<String> uniqueIds = new HashSet<>();

        for (int i = 0; i < elements.length(); i++) {
            JSONObject el = elements.getJSONObject(i);
            String idStr = String.valueOf(el.get("id")); // Can be string "queen skin" or int
            String name = el.optString("name", "Unknown Item");

            if (idStr.isEmpty())
                continue; // Skip empty ids if any

            if (playerData.containsKey(idStr)) {
                int count = playerData.get(idStr);
                if (count > 0) {
                    System.out.println("DEBUG:   -> Found " + name + " (ID: " + idStr + ") Count: " + count);
                    if (type.equals("quantity")) {
                        uniqueIds.add(idStr); // Just to be safe if json lists same id twice?
                    } else {
                        // Count
                        userValue += count;
                    }
                }
            }
        }

        if (type.equals("quantity")) {
            // Recalculate based on unique IDs user has
            for (String id : uniqueIds) {
                if (playerData.containsKey(id) && playerData.get(id) > 0) {
                    userValue++;
                }
            }
        }

        int finalValue = userValue;
        System.out
                .println("DEBUG: FinalValue=" + finalValue + " > Allowed=" + allowed + " -> " + (finalValue > allowed));
        return finalValue > allowed;
    }

    private static String getItemName(String dataId) {
        String name = ImageMapCache.getName(dataId);
        if (name != null)
            return name;
        return "Item " + dataId;
    }
}
