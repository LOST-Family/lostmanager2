package lostmanager.commands.coc.memberlist;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import lostmanager.commands.coc.memberlist.MitgliedOrt.Art;
import lostmanager.commands.coc.memberlist.MitgliedOrt.Familie;
import lostmanager.commands.coc.memberlist.MitgliedOrt.Ort;

/**
 * Abgleich 10.12.2026: LOST 5 hatte 54 eingetragene Mitglieder, ingame 43. Von
 * den 16 Fehlenden steckten 12 in den CWL-Ablegern von LOST 5, 3 in LOST 8 und
 * einer abgemeldet in einem fremden Clan. /memberstatus muss das trennen.
 */
class MitgliedOrtTest {

	static final String LOST5 = "#2QC0QQPQ2", LOST8 = "#2RUJPG9JC", L5CWL2 = "#2R8082GYC", L8CWL = "#2J8LYGUP0";
	static final Familie FAMILIE = new Familie(
			Map.of(LOST5, "LOST 5", LOST8, "LOST 8", L5CWL2, "Lost 5 CWL 2", L8CWL, "LOST 8 CWL"),
			Map.of(L5CWL2, LOST5, L8CWL, LOST8));

	static String profil(String clanTag, String clanName) {
		return clanTag == null ? "{\"tag\":\"#P\",\"name\":\"x\"}"
				: "{\"tag\":\"#P\",\"name\":\"x\",\"clan\":{\"tag\":\"" + clanTag + "\",\"name\":\"" + clanName + "\"}}";
	}

	@Test
	void eigenerCwlAblegerIstKeinAbgang() {
		Ort o = MitgliedOrt.einordnen(LOST5, profil(L5CWL2, "ingame anders"), FAMILIE);
		assertEquals(Art.EIGENER_NEBENCLAN, o.art());
		assertEquals("Lost 5 CWL 2", o.clanName(), "Name aus der Datenbank, nicht der Ingame-Name");
	}

	@Test
	void fremderCwlAblegerUndHauptclanSindAndererLostClan() {
		assertEquals(Art.ANDERER_LOST_CLAN, MitgliedOrt.einordnen(LOST5, profil(L8CWL, "x"), FAMILIE).art());
		assertEquals(Art.ANDERER_LOST_CLAN, MitgliedOrt.einordnen(LOST5, profil(LOST8, "x"), FAMILIE).art());
	}

	@Test
	void fremderClanOhneClanUndKaputtesProfil() {
		Ort fremd = MitgliedOrt.einordnen(LOST5, profil("#2J2V99CCQ", "LOST 9"), FAMILIE);
		assertEquals(Art.FREMDER_CLAN, fremd.art());
		assertEquals("LOST 9", fremd.clanName(), "unbekannter Clan: Ingame-Name, damit die Vize ihn erkennen");
		assertEquals(Art.OHNE_CLAN, MitgliedOrt.einordnen(LOST5, profil(null, null), FAMILIE).art());
		assertEquals(Art.UNBEKANNT, MitgliedOrt.einordnen(LOST5, null, FAMILIE).art());
		assertEquals(Art.UNBEKANNT, MitgliedOrt.einordnen(LOST5, "kein json", FAMILIE).art());
		assertEquals(Art.OHNE_CLAN, MitgliedOrt.einordnen(LOST5, "{\"clan\":null}", FAMILIE).art());
	}

	@Test
	void zusatzText() {
		assertEquals(" → ohne Clan", MitgliedOrt.zusatz(new Ort(Art.OHNE_CLAN, "")));
		assertEquals(" → Profil nicht abrufbar", MitgliedOrt.zusatz(new Ort(Art.UNBEKANNT, "")));
		assertEquals(" → LOST 8", MitgliedOrt.zusatz(new Ort(Art.ANDERER_LOST_CLAN, "LOST 8")));
	}

	@Test
	void listeTrenntNachOrtUndAbgangOben() {
		String t = memberstatus.nichtImClanText(List.of(
				new memberstatus.NichtImClan("Cwler (#A)", new Ort(Art.EIGENER_NEBENCLAN, "Lost 5 CWL 2"), false),
				new memberstatus.NichtImClan("Weg_1 (#B)", new Ort(Art.FREMDER_CLAN, "HONK"), false),
				new memberstatus.NichtImClan("Pause (#C)", new Ort(Art.OHNE_CLAN, ""), true),
				new memberstatus.NichtImClan("Gast (#D)", new Ort(Art.ANDERER_LOST_CLAN, "LOST 8"), false)));
		int weg = t.indexOf("austragen?"), anderer = t.indexOf("anderen LOST-Clan"), neben = t.indexOf("eigenen Nebenclan");
		assertTrue(weg >= 0 && weg < anderer && anderer < neben, t);
		assertTrue(t.contains("Weg\\_1 (\\#B) → HONK"), "Markdown im Namen entschärft: " + t);
		assertTrue(t.contains("Pause (\\#C) → ohne Clan (abgemeldet)"), t);
		assertTrue(t.indexOf("Pause") > t.indexOf("Abgemeldet, ingame außerhalb"), "Abgemeldete nicht unter „austragen?“: " + t);
		assertTrue(t.indexOf("Abgemeldet, ingame außerhalb") > weg, t);
		assertTrue(t.indexOf("Cwler") > neben, t);
		assertEquals("", memberstatus.nichtImClanText(List.of()));
		assertFalse(memberstatus.nichtImClanText(List.of(
				new memberstatus.NichtImClan("Cwler (#A)", new Ort(Art.EIGENER_NEBENCLAN, "X"), false)))
				.contains("austragen"), "leere Abschnitte erscheinen nicht");
	}

	@Test
	void nullInfoStuerztNicht() {
		// getInfoStringDB liefert bei Fehlern null
		assertTrue(memberstatus.nichtImClanText(List.of(
				new memberstatus.NichtImClan(null, new Ort(Art.OHNE_CLAN, ""), false))).contains("null"));
	}
}
