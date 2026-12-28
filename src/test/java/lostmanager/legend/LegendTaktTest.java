package lostmanager.legend;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.mockito.Mockito;

import lostmanager.Bot;
import lostmanager.apiutil.ApiUtil;
import lostmanager.dbutil.DBUtil;
import lostmanager.testhilfe.RollenBasis;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.requests.restaction.AuditableRestAction;
import net.dv8tion.jda.api.requests.restaction.MessageCreateAction;

/**
 * Der Takt von {@link LegendWertung} mit Uhr, Datenbank, CoC-API und Discord:
 * Tageswechsel/Post-Fenster, Endstand-Erkennung, Season-Abschluss, Trophy-Hunt-Woche
 * Dezember 2026 (21.–27.12.) samt verspätetem API-Wechsel an beiden Enden, Auswertung
 * 35 min nach Wochenende, Sieger und Vormonatssperre über den Jahreswechsel,
 * Rollenabgleich nur im Fenster. Wegwerf-Datenbank (RollenBasis prüft „legendtest“),
 * CoC-API als lokale Attrappe, Discord als Mockito-Attrappen.
 */
class LegendTaktTest extends RollenBasis {

	static final long S2 = Instant.parse("2026-11-30T05:00:00Z").getEpochSecond(); // Season 2
	static final long S3 = Instant.parse("2026-12-28T05:00:00Z").getEpochSecond(); // Season 3
	static final long WOCHE_VOR = Instant.parse("2026-12-14T05:00:00Z").getEpochSecond();
	static final long HUNT_DEZ = Instant.parse("2026-12-21T05:00:00Z").getEpochSecond();
	static final long WOCHE_NACH = Instant.parse("2026-12-28T05:00:00Z").getEpochSecond();

	/** Eine Kanal-Attrappe, die jeden Post samt erlaubter Erwähnungen aufschreibt. */
	static class Kanal {
		final TextChannel kanal = mock(TextChannel.class);
		final List<String> texte = new CopyOnWriteArrayList<>();
		final List<Collection<?>> erwaehnungen = new CopyOnWriteArrayList<>();
		final List<String> rollenPings = new CopyOnWriteArrayList<>();
		/** Ab dem wievielten Senden (0-basiert) Discord ablehnt; -1 = nie. */
		volatile int fehlerAb = -1;

		@SuppressWarnings("unchecked")
		Kanal() {
			when(kanal.sendMessage(any(CharSequence.class))).thenAnswer(i -> {
				String text = i.getArgument(0).toString();
				MessageCreateAction aktion = mock(MessageCreateAction.class, Answers.RETURNS_SELF);
				Mockito.doAnswer(x -> {
					erwaehnungen.add(x.getArgument(0));
					return aktion;
				}).when(aktion).setAllowedMentions(any());
				Mockito.doAnswer(x -> {
					for (Object o : x.getArguments()) {
						if (o instanceof Object[] mehrere) {
							for (Object p : mehrere) {
								rollenPings.add(String.valueOf(p));
							}
						} else {
							rollenPings.add(String.valueOf(o));
						}
					}
					return aktion;
				}).when(aktion).mentionRoles(any(String[].class));
				when(aktion.complete()).thenAnswer(x -> {
					if (fehlerAb >= 0 && texte.size() >= fehlerAb) {
						throw new RuntimeException("Discord: 503");
					}
					texte.add(text);
					Message m = mock(Message.class);
					when(m.getId()).thenReturn(String.valueOf(1000 + texte.size()));
					return m;
				});
				return aktion;
			});
		}

		String alles() {
			return String.join("\n", texte);
		}
	}

	Kanal pd, hunt;
	Role trophyRolle;
	final List<Member> mitRolle = new CopyOnWriteArrayList<>();

	@BeforeEach
	void legendAufbau() throws Exception {
		LegendWertung.tabellen();
		for (String t : List.of("legend_spieler", "legend_beobachtung", "legend_tageswert", "legend_stichprobe",
				"legend_korrektur", "legend_meldung", "trophyhunt_sieger", "perfectday_sieger")) {
			DBUtil.executeUpdate("DELETE FROM " + t);
		}
		DBUtil.executeUpdate("DELETE FROM players WHERE coc_tag LIKE '#LG%'");
		ApiUtil.PAUSE.erfolg();
		setze("letzteSuche", Instant.EPOCH);
		setze("letzteErfolgreicheSuche", Instant.EPOCH);
		setze("letzterRollenabgleich", Instant.EPOCH);
		setze("rolleFehltGemeldet", false);

		pd = new Kanal();
		hunt = new Kanal();
		when(Bot.getJda().getTextChannelById(LegendWertung.PD_KANAL)).thenReturn(pd.kanal);
		when(Bot.getJda().getTextChannelById(LegendWertung.HUNT_KANAL)).thenReturn(hunt.kanal);

		// Rolle „Trophyhunt“: JDA-Kette guild.addRoleToMember(..).reason(..).queue(ok, fehler)
		mitRolle.clear();
		if (!LegendWertung.ROLLE.isEmpty()) {
			trophyRolle = mock(Role.class);
			when(trophyRolle.getId()).thenReturn(LegendWertung.ROLLE);
			rollen.put(LegendWertung.ROLLE, trophyRolle);
			Member selbst = mock(Member.class);
			when(selbst.canInteract(any(Role.class))).thenReturn(true);
			when(guild.getSelfMember()).thenReturn(selbst);
			when(guild.getMembersWithRoles(any(Role[].class))).thenAnswer(i -> new ArrayList<>(mitRolle));
			when(guild.addRoleToMember(any(Member.class), any(Role.class)))
					.thenAnswer(i -> rollenAktion("+ " + i.getArgument(0, Member.class).getId()));
			when(guild.removeRoleFromMember(any(Member.class), any(Role.class)))
					.thenAnswer(i -> rollenAktion("- " + i.getArgument(0, Member.class).getId()));
		}
	}

	@SuppressWarnings("unchecked")
	private AuditableRestAction<Void> rollenAktion(String text) {
		AuditableRestAction<Void> a = mock(AuditableRestAction.class, Answers.RETURNS_SELF);
		Mockito.doAnswer(i -> {
			rollenAenderungen.add(text);
			return null;
		}).when(a).queue(any(), any());
		return a;
	}

	static void setze(String feld, Object wert) throws Exception {
		java.lang.reflect.Field f = LegendWertung.class.getDeclaredField(feld);
		f.setAccessible(true);
		f.set(null, wert);
	}

	static Instant t(String s) {
		return Instant.parse(s);
	}

	/** Alle Clans der Datenbank beantworten (sonst gilt die Suche als gescheitert), LOST-Clan 1 mit diesen Mitgliedern. */
	void clanListe(String... mitglieder) {
		for (String c : DBUtil.getArrayListFromSQL("SELECT tag FROM clans", String.class)) {
			API.put("/clans/" + c, "{\"memberList\":[]}");
		}
		StringBuilder sb = new StringBuilder("{\"memberList\":[");
		for (int i = 0; i + 2 < mitglieder.length; i += 3) {
			sb.append(i > 0 ? "," : "").append("{\"tag\":\"").append(mitglieder[i]).append("\",\"name\":\"")
					.append(mitglieder[i + 1]).append("\",\"leagueTier\":{\"name\":\"").append(mitglieder[i + 2])
					.append("\"}}");
		}
		API.put("/clans/" + CLAN1, sb.append("]}").toString());
	}

	void spielerApi(String tag, String name, String liga, long saison, int pokale) {
		API.put("/players/" + tag, "{\"tag\":\"" + tag + "\",\"name\":\"" + name + "\",\"trophies\":" + pokale
				+ ",\"currentLeagueSeasonId\":" + saison + ",\"leagueTier\":{\"name\":\"" + liga + "\"}}");
	}

	/** Kampf fürs Protokoll: Typ, Angriff?, Sterne, Prozent, Beginn (UTC), Gegner. */
	static String kampf(String typ, boolean angriff, int sterne, int prozent, String beginn, String gegner) {
		String zeit = beginn.replace("-", "").replace(":", "").replace("Z", ".000Z");
		return "{\"battleType\":\"" + typ + "\",\"attack\":" + angriff + ",\"stars\":" + sterne
				+ ",\"destructionPercentage\":" + prozent + ",\"battleTimestamp\":\"" + zeit
				+ "\",\"battleTime\":120,\"opponentPlayerTag\":\"" + gegner + "\"}";
	}

	void protokoll(String tag, String... kaempfe) {
		API.put("/players/" + tag + "/battlelog", "{\"items\":[" + String.join(",", kaempfe) + "]}");
	}

	void verknuepfen(String tag, String discordId, String name) {
		DBUtil.executeUpdate("INSERT INTO players (coc_tag, discord_id, name) VALUES (?, ?, ?)", tag, discordId, name);
	}

	Integer tageswert(String tag, String liga, LocalDate tagDatum) {
		return DBUtil.getValueFromSQL("SELECT angriffspokale FROM legend_tageswert WHERE player_tag = ? AND liga = ? "
				+ "AND legend_tag = ?", Integer.class, tag, liga, tagDatum);
	}

	// ------------------------------------------------------------------
	// Trophy Hunt Dezember 2026 – die ganze Woche durch den Takt
	// ------------------------------------------------------------------

	@Test
	void huntWocheDezemberVonVorwocheBisAuswertung() throws Exception {
		String hanna = "#LGH1";
		verknuepfen(hanna, "910000000000000501", "Hanna");
		Member m = mitglied("910000000000000501");
		clanListe(hanna, "Hanna", LegendRegeln.LIGA_2);
		String alt = kampf("ranked", true, 3, 100, "2026-12-20T10:00:00Z", "#ALT");

		// So 20.12., kurz vor Wochenbeginn: gefunden, aber Legend II wird außerhalb des Hunts nicht verfolgt.
		spielerApi(hanna, "Hanna", LegendRegeln.LIGA_2, WOCHE_VOR, 1200);
		protokoll(hanna, alt);
		LegendWertung.tick(t("2026-12-21T04:50:00Z"));
		assertEquals(LegendRegeln.LIGA_2, DBUtil.getValueFromSQL("SELECT liga FROM legend_spieler WHERE player_tag = ?",
				String.class, hanna));
		assertNull(LegendWertung.ladeBeobachtung(hanna), "Legend II vor dem Hunt nicht beobachten");
		// Rollenfenster (Vorwoche 14.12.–Hunt-Ende) läuft schon: Hanna bekommt die Rolle.
		if (trophyRolle != null && !LegendWertung.ROLLEN_AUSNAHMEN.contains("910000000000000501")) {
			// „Berechtigt“ heißt gesehen > now() - 6 h (Wanduhr der Datenbank, nicht die simulierte Zeit). Die
			// simulierte Zeit liegt am 21.12. 04:50, die Wanduhr später – sonst wäre der Test nur am Tag selbst grün.
			DBUtil.executeUpdate("UPDATE legend_spieler SET gesehen = now() WHERE player_tag = ?", hanna);
			setze("letzterRollenabgleich", Instant.EPOCH);
			LegendWertung.rollePruefen(t("2026-12-21T04:50:00Z"));
			assertTrue(rollenAenderungen.contains("+ 910000000000000501"), rollenAenderungen.toString());
		}

		// Mo 05:00:30: Hunt läuft, die API zeigt aber noch die alte Woche – nur merken, nichts buchen.
		LegendWertung.tick(t("2026-12-21T05:00:30Z"));
		assertNotNull(LegendWertung.ladeBeobachtung(hanna));
		assertEquals(WOCHE_VOR, LegendWertung.ladeBeobachtung(hanna).saison());
		// 05:01: noch immer alte Woche, Hanna greift schon in der neuen an.
		String a1 = kampf("ranked", true, 3, 100, "2026-12-21T05:00:40Z", "#G1");
		protokoll(hanna, a1, alt);
		LegendWertung.tick(t("2026-12-21T05:01:00Z"));
		assertNull(tageswert(hanna, LegendRegeln.LIGA_2, LocalDate.of(2026, 12, 21)));
		assertNull(tageswert(hanna, LegendRegeln.LIGA_2, LocalDate.of(2026, 12, 20)),
				"Angriff der Vorwoche darf nicht in den Hunt");

		// 05:05: API schaltet um – alles seit Wochenbeginn zählt, auch der Angriff in der Lücke.
		String a2 = kampf("ranked", true, 2, 70, "2026-12-21T05:03:00Z", "#G2"); // 16 + 20/3 = 22
		String v1 = kampf("ranked", false, 3, 100, "2026-12-21T05:04:00Z", "#V1"); // Verteidigung: 0, zählt nie
		protokoll(hanna, v1, a2, a1, alt);
		spielerApi(hanna, "Hanna", LegendRegeln.LIGA_2, HUNT_DEZ, 62);
		LegendWertung.tick(t("2026-12-21T05:05:00Z"));
		assertEquals(62, tageswert(hanna, LegendRegeln.LIGA_2, LocalDate.of(2026, 12, 21)));

		// Sonntag Abend: ein Angriff (Legend-Tag 27.12.).
		String a3 = kampf("ranked", true, 3, 100, "2026-12-27T19:00:00Z", "#G3");
		protokoll(hanna, a3, v1, a2, a1, alt);
		spielerApi(hanna, "Hanna", LegendRegeln.LIGA_2, HUNT_DEZ, 102);
		LegendWertung.tick(t("2026-12-27T20:00:00Z"));
		assertEquals(40, tageswert(hanna, LegendRegeln.LIGA_2, LocalDate.of(2026, 12, 27)));

		// Mo 28.12. 05:00:30: Woche vorbei, API zeigt sie noch (Nachlauf) – Angriff von 04:58 wird gebucht.
		String a4 = kampf("ranked", true, 3, 100, "2026-12-28T04:58:00Z", "#G4");
		protokoll(hanna, a4, a3, v1, a2, a1, alt);
		spielerApi(hanna, "Hanna", LegendRegeln.LIGA_2, HUNT_DEZ, 142);
		LegendWertung.tick(t("2026-12-28T05:00:30Z"));
		assertEquals(80, tageswert(hanna, LegendRegeln.LIGA_2, LocalDate.of(2026, 12, 27)));

		// 05:10: neue Woche. Ein Angriff von 04:59:30 kam erst jetzt ins Protokoll (Wochenabschluss),
		// einer der neuen Woche zählt nicht mehr.
		String a5 = kampf("ranked", true, 1, 50, "2026-12-28T04:59:30Z", "#G5"); // 5 + 49/9 = 10
		String a6 = kampf("ranked", true, 3, 100, "2026-12-28T05:06:00Z", "#G6");
		protokoll(hanna, a6, a5, a4, a3, v1, a2, a1, alt);
		spielerApi(hanna, "Hanna", LegendRegeln.LIGA_2, WOCHE_NACH, 40);
		LegendWertung.tick(t("2026-12-28T05:10:00Z"));
		assertEquals(90, tageswert(hanna, LegendRegeln.LIGA_2, LocalDate.of(2026, 12, 27)));
		assertNull(tageswert(hanna, LegendRegeln.LIGA_2, LocalDate.of(2026, 12, 28)), "neue Woche zählt nicht");
		assertNull(LegendWertung.ladeBeobachtung(hanna), "nach dem Wechsel nicht mehr verfolgt");

		// Auswertung frühestens 35 min nach Wochenende.
		LegendWertung.tick(t("2026-12-28T05:34:59Z"));
		assertTrue(hunt.texte.isEmpty(), hunt.alles());
		LegendWertung.tick(t("2026-12-28T05:35:00Z"));
		String text = hunt.alles();
		assertTrue(text.contains("Auswertung Woche 21.–27.12.2026"), text);
		assertTrue(text.contains("Gewinner: **Hanna** mit 152 Angriffspokalen"), text);
		assertTrue(text.contains("Einspruchsfrist bis 03.01.2027"), text);
		assertEquals("#LGH1", DBUtil.getValueFromSQL("SELECT player_tag FROM trophyhunt_sieger WHERE monat = '2026-12'",
				String.class));
		assertEquals(List.of(), hunt.erwaehnungen.get(0), "allgemein keine Pings, nur die eine Rolle");
		if (!LegendWertung.ROLLE.isEmpty()) {
			assertTrue(text.startsWith("<@&" + LegendWertung.ROLLE + ">\n# "), text);
			assertEquals(List.of(LegendWertung.ROLLE), hunt.rollenPings);
		}
		int posts = hunt.texte.size();

		// Weitere Takte und ein „Neustart“ (Merker im Speicher weg): kein zweiter Post.
		LegendWertung.tick(t("2026-12-28T05:36:00Z"));
		LegendWertung.huntPruefen(t("2026-12-29T12:00:00Z"));
		assertEquals(posts, hunt.texte.size());
		assertNotNull(m);
	}

	/**
	 * Wochenwechsel, wie er am 21.12.2026 wirklich kam (Journal + API um 05:46 UTC):
	 * bis ~05:14 alte Woche samt Pokalen, dann Pokale 0 bei noch alter ID („-1184 Pokale
	 * ohne passenden Kampf“), danach {@code currentLeagueSeasonId = 0} – die neue ID
	 * (Mo 05:00 UTC) kommt erst mit dem ersten Angriff, ein Angriff kann schon im
	 * Protokoll stehen, solange die API noch 0 nennt.
	 */
	@Test
	void huntWochenwechselMitSaisonNullBisZumErstenAngriff() {
		String ida = "#LGI1";
		verknuepfen(ida, "910000000000000511", "Ida");
		clanListe(ida, "Ida", LegendRegeln.LIGA_2);
		String alt1 = kampf("ranked", true, 3, 100, "2026-12-20T10:00:00Z", "#ALT1");
		String alt2 = kampf("ranked", false, 2, 60, "2026-12-20T11:00:00Z", "#ALT2");

		spielerApi(ida, "Ida", LegendRegeln.LIGA_2, WOCHE_VOR, 1184);
		protokoll(ida, alt2, alt1);
		LegendWertung.tick(t("2026-12-21T05:00:30Z"));
		LegendWertung.tick(t("2026-12-21T05:01:00Z"));
		// 05:14: Pokale auf 0, ID noch die alte.
		spielerApi(ida, "Ida", LegendRegeln.LIGA_2, WOCHE_VOR, 0);
		LegendWertung.tick(t("2026-12-21T05:14:00Z"));
		LegendWertung.tick(t("2026-12-21T05:21:00Z"));
		// 05:30: ID 0, niemand hat angegriffen.
		spielerApi(ida, "Ida", LegendRegeln.LIGA_2, 0, 0);
		LegendWertung.tick(t("2026-12-21T05:30:00Z"));
		LegendWertung.tick(t("2026-12-21T05:31:00Z"));
		assertNull(tageswert(ida, LegendRegeln.LIGA_2, LocalDate.of(2026, 12, 21)));
		assertNull(tageswert(ida, LegendRegeln.LIGA_2, LocalDate.of(2026, 12, 20)), "Vorwoche zählt nie");

		// 07:00: erster Angriff steht im Protokoll, die API nennt noch 0.
		String a1 = kampf("ranked", true, 2, 80, "2026-12-21T06:55:00Z", "#G1"); // 16 + 30/3 = 26
		protokoll(ida, a1, alt2, alt1);
		spielerApi(ida, "Ida", LegendRegeln.LIGA_2, 0, 26);
		LegendWertung.tick(t("2026-12-21T07:00:00Z"));
		// 07:01: neue ID – der Angriff aus der Lücke zählt, genau einmal.
		spielerApi(ida, "Ida", LegendRegeln.LIGA_2, HUNT_DEZ, 26);
		LegendWertung.tick(t("2026-12-21T07:01:00Z"));
		assertEquals(26, tageswert(ida, LegendRegeln.LIGA_2, LocalDate.of(2026, 12, 21)));
		assertEquals(HUNT_DEZ, LegendWertung.ladeBeobachtung(ida).saison());

		// Zweiter Angriff, normal weiter.
		String a2 = kampf("ranked", true, 3, 100, "2026-12-21T09:00:00Z", "#G2");
		protokoll(ida, a2, a1, alt2, alt1);
		spielerApi(ida, "Ida", LegendRegeln.LIGA_2, HUNT_DEZ, 66);
		LegendWertung.tick(t("2026-12-21T09:05:00Z"));
		LegendWertung.tick(t("2026-12-21T09:06:00Z"));
		assertEquals(66, tageswert(ida, LegendRegeln.LIGA_2, LocalDate.of(2026, 12, 21)));
		assertEquals(2, DBUtil.getValueFromSQL("SELECT angriffe FROM legend_tageswert WHERE player_tag = ? AND liga = ? "
				+ "AND legend_tag = ?", Integer.class, ida, LegendRegeln.LIGA_2, LocalDate.of(2026, 12, 21)));
		assertEquals(HUNT_DEZ, DBUtil.getValueFromSQL("SELECT saison FROM legend_tageswert WHERE player_tag = ? "
				+ "AND legend_tag = ?", Long.class, ida, LocalDate.of(2026, 12, 21)));
	}

	// ------------------------------------------------------------------
	// Trophy Hunt: Auswertungsfenster, Sperre, Gleichstand, Fehler
	// ------------------------------------------------------------------

	@Test
	void huntAuswertungNurImFensterUndGenauEinmal() {
		verknuepfen("#LGA", "910000000000000601", "Anna");
		LegendWertung.buchen("#LGA", "Anna", LegendRegeln.LIGA_2, HUNT_DEZ, Map.of(LocalDate.of(2026, 12, 22), 300), 8,
				0, false);
		// Hunt-Woche Dezember: Montag 21.12. bis Sonntag 27.12.; der 28.12. gehört nicht mehr dazu.
		LegendWertung.buchen("#LGA", "Anna", LegendRegeln.LIGA_2, WOCHE_NACH, Map.of(LocalDate.of(2026, 12, 28), 999),
				8, 0, false);
		LegendWertung.buchen("#LGA", "Anna", LegendRegeln.LIGA_2, WOCHE_VOR, Map.of(LocalDate.of(2026, 12, 20), 999), 8,
				0, false);

		LegendWertung.huntPruefen(t("2026-12-27T23:00:00Z")); // Woche läuft noch
		LegendWertung.huntPruefen(t("2026-12-28T05:34:00Z"));
		assertTrue(hunt.texte.isEmpty());
		// Zu spät (Bot lag über zwei Tage still): nicht mehr nachträglich posten.
		LegendWertung.huntPruefen(t("2026-12-30T05:00:01Z"));
		assertTrue(hunt.texte.isEmpty());

		LegendWertung.huntPruefen(t("2026-12-30T05:00:00Z"));
		assertTrue(hunt.alles().contains("Gewinner: **Anna** mit 300 Angriffspokalen"), hunt.alles());
		int n = hunt.texte.size();
		LegendWertung.huntPruefen(t("2026-12-30T05:00:00Z"));
		assertEquals(n, hunt.texte.size());
		assertTrue(pd.texte.isEmpty(), "Hunt geht nur in den Hunt-Kanal");
	}

	@Test
	void huntJanuar2027SperrtDenDezembersiegerAlsPerson() {
		long jan = LegendRegeln.huntStart(YearMonth.of(2027, 1)).getEpochSecond();
		assertEquals(t("2027-01-18T05:00:00Z").getEpochSecond(), jan);
		assertTrue(LegendWertung.istHuntSaison(jan));
		assertTrue(LegendWertung.istHuntSaison(HUNT_DEZ));
		assertFalse(LegendWertung.istHuntSaison(WOCHE_VOR));
		assertFalse(LegendWertung.istHuntSaison(WOCHE_NACH));
		assertFalse(LegendWertung.istHuntSaison(0));

		verknuepfen("#LGHA", "910000000000000701", "Hanna");
		verknuepfen("#LGHZ", "910000000000000701", "Hanna Zweit"); // dieselbe Person, anderer Account
		verknuepfen("#LGB", "910000000000000702", "Ben");
		DBUtil.executeUpdate("INSERT INTO trophyhunt_sieger (monat, player_tag, discord_id, name, pokale) VALUES "
				+ "('2026-12', '#LGHA', '910000000000000701', 'Hanna', 500)");
		LegendWertung.buchen("#LGHZ", "Hanna Zweit", LegendRegeln.LIGA_2, jan, Map.of(LocalDate.of(2027, 1, 20), 400),
				10, 0, false);
		LegendWertung.buchen("#LGB", "Ben", LegendRegeln.LIGA_2, jan, Map.of(LocalDate.of(2027, 1, 24), 250), 7, 0,
				false);

		LegendWertung.huntPruefen(t("2027-01-25T05:35:00Z"));
		String text = hunt.alles();
		assertTrue(text.contains("Auswertung Woche 18.–24.01.2027"), text);
		assertTrue(text.contains("Gewinner: **Ben** mit 250"), text);
		assertTrue(text.contains("**Hanna Zweit** – 400 · Vormonatssieger"), text);
		assertEquals("#LGB", DBUtil.getValueFromSQL("SELECT player_tag FROM trophyhunt_sieger WHERE monat = '2027-01'",
				String.class));
	}

	@Test
	void huntGleichstandTraegtKeinenSiegerEin() {
		verknuepfen("#LGA", "910000000000000601", "Anna");
		verknuepfen("#LGB", "910000000000000602", "Bert");
		LegendWertung.buchen("#LGA", "Anna", LegendRegeln.LIGA_2, HUNT_DEZ, Map.of(LocalDate.of(2026, 12, 22), 300), 8,
				0, false);
		LegendWertung.buchen("#LGB", "Bert", LegendRegeln.LIGA_2, HUNT_DEZ, Map.of(LocalDate.of(2026, 12, 27), 300), 8,
				0, false);
		LegendWertung.huntPruefen(t("2026-12-28T05:35:00Z"));
		assertTrue(hunt.alles().contains("Gleichstand: **Anna** und **Bert** mit 300"), hunt.alles());
		assertNull(DBUtil.getValueFromSQL("SELECT player_tag FROM trophyhunt_sieger WHERE monat = '2026-12'",
				String.class), "Gleichstand: 1vs1 entscheidet, Sieger trägt die Orga nach");
	}

	@Test
	void huntOhneAngriffeWirdStillAbgehakt() {
		LegendWertung.huntPruefen(t("2026-12-28T05:35:00Z"));
		assertTrue(hunt.texte.isEmpty());
		assertTrue(LegendWertung.gemeldet("trophyhunt", "2026-12"));
	}

	@Test
	void huntPostScheitertDannKeinSiegerUndSpaeterNeu() {
		verknuepfen("#LGA", "910000000000000601", "Anna");
		LegendWertung.buchen("#LGA", "Anna", LegendRegeln.LIGA_2, HUNT_DEZ, Map.of(LocalDate.of(2026, 12, 22), 300), 8,
				0, false);
		hunt.fehlerAb = 0;
		LegendWertung.huntPruefen(t("2026-12-28T05:35:00Z"));
		assertTrue(hunt.texte.isEmpty());
		assertFalse(LegendWertung.gemeldet("trophyhunt", "2026-12"), "Anspruch muss freigegeben sein");
		assertNull(DBUtil.getValueFromSQL("SELECT player_tag FROM trophyhunt_sieger WHERE monat = '2026-12'",
				String.class));
		hunt.fehlerAb = -1;
		LegendWertung.huntPruefen(t("2026-12-28T05:35:30Z"));
		assertFalse(hunt.texte.isEmpty());
		assertEquals("#LGA", DBUtil.getValueFromSQL("SELECT player_tag FROM trophyhunt_sieger WHERE monat = '2026-12'",
				String.class));
	}

	@Test
	void kanalFehltDannKeinAnspruch() {
		LegendWertung.buchen("#LGA", "Anna", LegendRegeln.LIGA_2, HUNT_DEZ, Map.of(LocalDate.of(2026, 12, 22), 300), 8,
				0, false);
		when(Bot.getJda().getTextChannelById(LegendWertung.HUNT_KANAL)).thenReturn(null);
		LegendWertung.huntPruefen(t("2026-12-28T05:35:00Z"));
		assertFalse(LegendWertung.gemeldet("trophyhunt", "2026-12"));
	}

	// ------------------------------------------------------------------
	// Perfect Day: Tageswechsel, Post-Fenster, Endstand, Season-Abschluss
	// ------------------------------------------------------------------

	void pdDaten(long saison, LocalDate tag) {
		verknuepfen("#LGA", "910000000000000601", "Anna");
		verknuepfen("#LGB", "910000000000000602", "Bert");
		LegendWertung.buchen("#LGA", "Anna", LegendRegeln.LIGA_1, saison, Map.of(tag, 320), 8, 0, false);
		LegendWertung.buchen("#LGB", "Bert", LegendRegeln.LIGA_1, saison, Map.of(tag, 250), 8, 0, false);
	}

	void beobachtet(long saison) {
		DBUtil.executeUpdate("DELETE FROM legend_beobachtung");
		DBUtil.executeUpdate("INSERT INTO legend_beobachtung (player_tag, liga, saison, pokale, zeit) VALUES "
				+ "('#LGA', ?, ?, 5000, now()), ('#LGB', ?, ?, 5000, now())", LegendRegeln.LIGA_1, saison,
				LegendRegeln.LIGA_1, saison);
	}

	@Test
	void perfectDayPostFensterAbFuenfUhrAcht() {
		LocalDate d10 = LocalDate.of(2026, 12, 10);
		pdDaten(S2, d10);
		beobachtet(S2);
		LegendWertung.perfectDayPruefen(t("2026-12-11T05:07:59Z"));
		assertTrue(pd.texte.isEmpty(), "vor 05:08 UTC nicht");
		// Kurz nach Mitternacht Berlin ist in UTC noch der Vortag – kein Post für einen halben Tag.
		LegendWertung.perfectDayPruefen(t("2026-12-10T23:30:00Z"));
		assertTrue(pd.texte.isEmpty());

		LegendWertung.perfectDayPruefen(t("2026-12-11T05:08:00Z"));
		String text = pd.alles();
		assertTrue(text.contains("Punktestand 11.12.2026"), text);
		// Bonus ab Season 2: 320 → 32 + 20, 250 → 25 + 2
		assertTrue(text.contains("**Anna** – 52 (+52, davon +20 Bonus)"), text);
		assertTrue(text.contains("**Bert** – 27 (+27, davon +2 Bonus)"), text);
		assertEquals(List.of(), pd.erwaehnungen.get(0), "Tagespost pingt niemanden");
		int n = pd.texte.size();
		LegendWertung.perfectDayPruefen(t("2026-12-11T05:08:30Z"));
		LegendWertung.perfectDayPruefen(t("2026-12-11T10:59:00Z"));
		assertEquals(n, pd.texte.size(), "genau einmal");
		assertTrue(LegendWertung.gemeldet("perfectday", "2026-12-10"));
	}

	@Test
	void perfectDayNachSechsStundenNichtMehr() {
		LocalDate d10 = LocalDate.of(2026, 12, 10);
		pdDaten(S2, d10);
		beobachtet(S2);
		LegendWertung.perfectDayPruefen(t("2026-12-11T11:00:01Z"));
		assertTrue(pd.texte.isEmpty());
		assertFalse(LegendWertung.gemeldet("perfectday", "2026-12-10"));
	}

	@Test
	void perfectDayPostScheitertWirdFreigegebenUndNachgeholt() {
		LocalDate d10 = LocalDate.of(2026, 12, 10);
		pdDaten(S2, d10);
		beobachtet(S2);
		pd.fehlerAb = 0;
		LegendWertung.perfectDayPruefen(t("2026-12-11T05:08:00Z"));
		assertFalse(LegendWertung.gemeldet("perfectday", "2026-12-10"));
		pd.fehlerAb = -1;
		LegendWertung.perfectDayPruefen(t("2026-12-11T05:08:30Z"));
		assertTrue(pd.alles().contains("Punktestand 11.12.2026"));
		assertNotNull(DBUtil.getValueFromSQL("SELECT nachrichten FROM legend_meldung WHERE art = 'perfectday' "
				+ "AND schluessel = '2026-12-10'", String.class));
	}

	/** Season 2 endet am 28.12.2026 05:00 UTC (vier volle Wochen) – Endstand erst mit der neuen Saison. */
	@Test
	void endstandWartetAufDieNeueSaisonUndDannAbschluss() {
		LocalDate d27 = LocalDate.of(2026, 12, 27);
		// Season 1 (für die Nummer) und Season 2
		LegendWertung.buchen("#LGX", "Alt", LegendRegeln.LIGA_1, LegendDatenbankTest.SAISON,
				Map.of(LocalDate.of(2026, 11, 20), 40), 1, 0, false);
		pdDaten(S2, d27);
		beobachtet(S2);
		DBUtil.executeUpdate("INSERT INTO legend_spieler (player_tag, name, liga, gesehen) VALUES "
				+ "('#LGA', 'Anna', ?, now()), ('#LGB', 'Bert', ?, now())", LegendRegeln.LIGA_1, LegendRegeln.LIGA_1);

		LegendWertung.perfectDayPruefen(t("2026-12-28T05:08:00Z"));
		LegendWertung.saisonAbschlussPruefen(t("2026-12-28T05:08:00Z"));
		assertTrue(pd.texte.isEmpty(), "API zeigt noch Season 2: warten");
		assertFalse(LegendWertung.gemeldet("perfectday", "2026-12-27"));

		beobachtet(S3);
		LegendWertung.saisonAbschlussPruefen(t("2026-12-28T05:40:00Z"));
		assertTrue(pd.texte.isEmpty(), "Abschluss erst nach der Tagesrangliste");
		LegendWertung.perfectDayPruefen(t("2026-12-28T05:40:00Z"));
		String tagespost = pd.alles();
		assertTrue(tagespost.contains("Endstand der Legend-Saison · 28.12.2026"), tagespost);
		int n = pd.texte.size();

		LegendWertung.saisonAbschlussPruefen(t("2026-12-28T05:40:30Z"));
		String abschluss = String.join("\n", pd.texte.subList(n, pd.texte.size()));
		assertTrue(abschluss.startsWith("<@910000000000000601> <@910000000000000602>"), abschluss);
		assertTrue(abschluss.contains("Season 2 beendet"), abschluss);
		assertEquals(java.util.EnumSet.of(Message.MentionType.USER), pd.erwaehnungen.get(n),
				"nur der Abschluss darf Nutzer pingen, keine Rollen/everyone");
		int m = pd.texte.size();
		// Genau einmal – auch nach einem Neustart.
		LegendWertung.saisonAbschlussPruefen(t("2026-12-28T06:00:00Z"));
		LegendWertung.saisonAbschlussPruefen(t("2026-12-29T06:00:00Z"));
		assertEquals(m, pd.texte.size());
		assertTrue(LegendWertung.gemeldet("perfectday-abschluss", String.valueOf(S2)));
	}

	private void abschlussSeasonEins(int anna, int bert) {
		LocalDate d29 = LocalDate.of(2026, 11, 29);
		verknuepfen("#LGA", "910000000000000601", "Anna");
		verknuepfen("#LGB", "910000000000000602", "Bert");
		LegendWertung.buchen("#LGA", "Anna", LegendRegeln.LIGA_1, LegendDatenbankTest.SAISON, Map.of(d29, anna), 8, 0, false);
		LegendWertung.buchen("#LGB", "Bert", LegendRegeln.LIGA_1, LegendDatenbankTest.SAISON, Map.of(d29, bert), 8, 0, false);
		beobachtet(S2);
		DBUtil.executeUpdate("INSERT INTO legend_meldung (art, schluessel, nachrichten) VALUES ('perfectday', '2026-11-29', '1')");
	}

	@Test
	void sperreSiegerWirdNurEinmalNachDemPostEingetragen() {
		abschlussSeasonEins(320, 250);
		LegendWertung.saisonAbschlussPruefen(t("2026-11-30T05:40:00Z"));
		assertFalse(pd.texte.isEmpty());
		assertEquals("#LGA", DBUtil.getValueFromSQL("SELECT player_tag FROM perfectday_sieger WHERE saison = ?",
				String.class, LegendDatenbankTest.SAISON));
		assertEquals("910000000000000601", DBUtil.getValueFromSQL("SELECT discord_id FROM perfectday_sieger", String.class));
		assertEquals(32, DBUtil.getValueFromSQL("SELECT punkte FROM perfectday_sieger", Integer.class));
		// Zweiter Lauf postet nicht, trägt nichts doppelt ein; ein späterer Versuch überschreibt nichts.
		int n = pd.texte.size();
		LegendWertung.saisonAbschlussPruefen(t("2026-11-30T06:00:00Z"));
		assertEquals(n, pd.texte.size());
		DBUtil.executeUpdate("INSERT INTO perfectday_sieger (saison, player_tag) VALUES (?, '#X') ON CONFLICT DO NOTHING",
				LegendDatenbankTest.SAISON);
		assertEquals(1L, DBUtil.getValueFromSQL("SELECT count(*) FROM perfectday_sieger", Long.class));
		assertEquals("#LGA", DBUtil.getValueFromSQL("SELECT player_tag FROM perfectday_sieger", String.class));
	}

	@Test
	void sperreKeinEintragBeiGleichstandOderWennNichtGepostet() {
		abschlussSeasonEins(300, 300);
		LegendWertung.saisonAbschlussPruefen(t("2026-11-30T05:40:00Z"));
		assertTrue(pd.alles().contains("Gleichstand an der Spitze"), pd.alles());
		assertEquals(0L, DBUtil.getValueFromSQL("SELECT count(*) FROM perfectday_sieger", Long.class));

		// Post scheitert: nichts eingetragen, Anspruch frei, später nachholbar
		DBUtil.executeUpdate("DELETE FROM legend_meldung WHERE art = 'perfectday-abschluss'");
		DBUtil.executeUpdate("UPDATE legend_tageswert SET angriffspokale = 200 WHERE player_tag = '#LGB'");
		pd.fehlerAb = 0;
		LegendWertung.saisonAbschlussPruefen(t("2026-11-30T05:41:00Z"));
		assertEquals(0L, DBUtil.getValueFromSQL("SELECT count(*) FROM perfectday_sieger", Long.class));
		pd.fehlerAb = -1;
		LegendWertung.saisonAbschlussPruefen(t("2026-11-30T05:42:00Z"));
		assertEquals(1L, DBUtil.getValueFromSQL("SELECT count(*) FROM perfectday_sieger", Long.class));
	}

	@Test
	void endstandKommtNichtDannPunktestandNachNeunzigMinuten() {
		LocalDate d27 = LocalDate.of(2026, 12, 27);
		pdDaten(S2, d27);
		beobachtet(S2);
		LegendWertung.perfectDayPruefen(t("2026-12-28T06:29:59Z"));
		assertTrue(pd.texte.isEmpty());
		LegendWertung.perfectDayPruefen(t("2026-12-28T06:30:00Z"));
		assertTrue(pd.alles().contains("Punktestand 28.12.2026"), pd.alles());
		// Season-Abschluss bleibt aus, solange keine neue Saison erkannt ist.
		LegendWertung.saisonAbschlussPruefen(t("2026-12-28T06:31:00Z"));
		assertFalse(LegendWertung.gemeldet("perfectday-abschluss", String.valueOf(S2)));
	}

	@Test
	void korrekturWirdVomTaktNieUeberschrieben() {
		LocalDate d10 = LocalDate.of(2026, 12, 10);
		LegendWertung.buchen("#LGA", "Anna", LegendRegeln.LIGA_1, S2, Map.of(d10, 200), 5, 0, false);
		DBUtil.executeUpdate("UPDATE legend_tageswert SET quelle = 'korrektur' WHERE player_tag = '#LGA'");
		LegendWertung.buchen("#LGA", "Anna", LegendRegeln.LIGA_1, S2, Map.of(d10, 40), 1, 0, false);
		LegendWertung.mindestens("#LGA", "Anna", LegendRegeln.LIGA_1, S2, d10, 300, 8, true);
		LegendWertung.buchen("#LGA", "Anna", LegendRegeln.LIGA_2, HUNT_DEZ, Map.of(d10, 40), 1, 0, false);
		assertEquals(200, tageswert("#LGA", LegendRegeln.LIGA_1, d10));
		assertEquals(5, DBUtil.getValueFromSQL("SELECT angriffe FROM legend_tageswert WHERE player_tag = '#LGA' "
				+ "AND liga = ?", Integer.class, LegendRegeln.LIGA_1));
	}

	@Test
	void frischAufgestiegenOhneSaisonBuchtInDieSaisonDerAnderen() {
		beobachtet(S2);
		LocalDate d10 = LocalDate.of(2026, 12, 10);
		LegendWertung.buchen("#LGN", "Neu", LegendRegeln.LIGA_1, 0, Map.of(d10, 40), 1, 0, false);
		assertEquals(S2, DBUtil.getValueFromSQL("SELECT saison FROM legend_tageswert WHERE player_tag = '#LGN'",
				Long.class));
	}

	// ------------------------------------------------------------------
	// Legend I durch den Takt: erste Sichtung mitten am Tag, dann jeder Angriff
	// ------------------------------------------------------------------

	@Test
	void legendEinsDurchDenTaktBisZumTagespost() {
		String lena = "#LGL1";
		verknuepfen(lena, "910000000000000801", "Lena");
		clanListe(lena, "Lena", LegendRegeln.LIGA_1);
		// Fr 11.12. 10:00 UTC: Bot startet, Lena hat heute schon zwei Angriffe gemacht (und einen gestern).
		String g = kampf("legend", true, 3, 100, "2026-12-11T04:30:00Z", "#X0");
		String k1 = kampf("legend", true, 3, 100, "2026-12-11T06:00:00Z", "#X1");
		String k2 = kampf("legend", true, 2, 80, "2026-12-11T07:00:00Z", "#X2"); // 16 + 30/3 = 26
		protokoll(lena, k2, k1, g);
		spielerApi(lena, "Lena", LegendRegeln.LIGA_1, S2, 5200);
		LegendWertung.tick(t("2026-12-11T10:00:00Z"));
		assertEquals(66, tageswert(lena, LegendRegeln.LIGA_1, LocalDate.of(2026, 12, 11)));
		assertNull(tageswert(lena, LegendRegeln.LIGA_1, LocalDate.of(2026, 12, 10)), "gestern nicht nachbuchen");

		// Ein weiterer Angriff um 10:20: +40.
		String k3 = kampf("legend", true, 3, 100, "2026-12-11T10:20:00Z", "#X3");
		protokoll(lena, k3, k2, k1, g);
		spielerApi(lena, "Lena", LegendRegeln.LIGA_1, S2, 5240);
		LegendWertung.tick(t("2026-12-11T10:23:00Z"));
		assertEquals(106, tageswert(lena, LegendRegeln.LIGA_1, LocalDate.of(2026, 12, 11)));
		// Derselbe Stand nochmal (Neustart: Merker im Speicher weg) – nichts doppelt.
		LegendWertung.tick(t("2026-12-11T10:23:30Z"));
		assertEquals(106, tageswert(lena, LegendRegeln.LIGA_1, LocalDate.of(2026, 12, 11)));

		// Sa 12.12. 05:08: Tagesrangliste vom 11.12. (10 Punkte, kein Bonus unter 240).
		LegendWertung.tick(t("2026-12-12T05:08:00Z"));
		assertTrue(pd.alles().contains("**Lena** – 10 (+10)"), pd.alles());
	}

	// ------------------------------------------------------------------
	// Rolle „Trophyhunt“
	// ------------------------------------------------------------------

	@Test
	void rolleNurImFensterUndNurAufFrischerGrundlage() throws Exception {
		assumeTrue(trophyRolle != null, "TROPHYHUNT_ROLLE_ID nicht gesetzt");
		verknuepfen("#LGR1", "910000000000000901", "Rita");
		verknuepfen("#LGR2", "910000000000000902", "Rolf");
		Member rita = mitglied("910000000000000901");
		Member rolf = mitglied("910000000000000902");
		DBUtil.executeUpdate("INSERT INTO legend_spieler (player_tag, name, liga, gesehen) VALUES "
				+ "('#LGR1', 'Rita', ?, now()), ('#LGR2', 'Rolf', ?, now())", LegendRegeln.LIGA_2, LegendRegeln.LIGA_1);
		mitRolle.add(rolf); // Rolf ist inzwischen Legend I

		// Außerhalb des Fensters (Anfang Dezember): nichts geben, nichts nehmen.
		LegendWertung.rollePruefen(t("2026-12-01T05:30:00Z"));
		assertTrue(rollenAenderungen.stream().noneMatch(s -> s.endsWith("910000000000000901")
				|| s.endsWith("910000000000000902")), rollenAenderungen.toString());

		// Im Fenster, aber die letzte Suche ist alt (API-Ausfall): kein Abgleich – nicht allen die Rolle nehmen.
		setze("letzteErfolgreicheSuche", t("2026-12-14T03:00:00Z"));
		LegendWertung.rollePruefen(t("2026-12-14T05:30:00Z"));
		assertTrue(rollenAenderungen.isEmpty(), rollenAenderungen.toString());
		// Vor 05:30 des Legend-Tages kein Abgleich.
		setze("letzteErfolgreicheSuche", t("2026-12-15T05:00:00Z"));
		setze("letzterRollenabgleich", t("2026-12-14T05:31:00Z"));
		LegendWertung.rollePruefen(t("2026-12-15T05:29:00Z"));
		assertTrue(rollenAenderungen.isEmpty(), rollenAenderungen.toString());
		// 05:30 mit frischer Suche: Rita +, Rolf −.
		LegendWertung.rollePruefen(t("2026-12-15T05:30:00Z"));
		assertTrue(rollenAenderungen.contains("+ 910000000000000901"), rollenAenderungen.toString());
		assertTrue(rollenAenderungen.contains("- 910000000000000902"), rollenAenderungen.toString());
		// Am selben Tag nicht noch einmal.
		rollenAenderungen.clear();
		LegendWertung.rollePruefen(t("2026-12-15T09:00:00Z"));
		assertTrue(rollenAenderungen.isEmpty());
		assertNotNull(rita);
	}

	@Test
	void ausnahmenVerlierenDieRolleAuchAusserhalbDesFensters() throws Exception {
		assumeTrue(trophyRolle != null && !LegendWertung.ROLLEN_AUSNAHMEN.isEmpty(), "keine Ausnahmen konfiguriert");
		String ausnahme = LegendWertung.ROLLEN_AUSNAHMEN.iterator().next();
		Member a = mitglied(ausnahme);
		Member b = mitglied("910000000000000903");
		mitRolle.add(a);
		mitRolle.add(b);
		LegendWertung.rollePruefen(t("2026-12-01T05:30:00Z"));
		assertEquals(List.of("- " + ausnahme), rollenAenderungen);

		// Im Fenster bekommt eine Ausnahme die Rolle auch mit Legend-II-Account nicht.
		rollenAenderungen.clear();
		mitRolle.clear();
		verknuepfen("#LGAU", ausnahme, "Ausnahme");
		DBUtil.executeUpdate("INSERT INTO legend_spieler (player_tag, name, liga, gesehen) VALUES ('#LGAU', 'A', ?, now())",
				LegendRegeln.LIGA_2);
		setze("letzteErfolgreicheSuche", t("2026-12-21T05:00:00Z"));
		LegendWertung.rollePruefen(t("2026-12-21T05:30:00Z"));
		assertFalse(rollenAenderungen.contains("+ " + ausnahme), rollenAenderungen.toString());
	}

	@Test
	void ohneDiscordTutDerTaktNichts() {
		Bot.setJda(null);
		LegendWertung.tick(t("2026-12-28T05:35:00Z"));
		assertFalse(LegendWertung.gemeldet("trophyhunt", "2026-12"));
	}

	// ------------------------------------------------------------------
	// LEGEND_TROCKEN=1: nichts posten, keine Rollen, nichts als gemeldet eintragen
	// ------------------------------------------------------------------

	@Test
	void trockenlaufPostetNichtsUndVerbrauchtKeinenAnspruch() throws Exception {
		boolean vorher = LegendWertung.TROCKEN;
		LegendWertung.TROCKEN = true;
		try {
			java.lang.reflect.Field f = LegendWertung.class.getDeclaredField("trockenGemeldet");
			f.setAccessible(true);
			((java.util.Set<?>) f.get(null)).clear();
			LocalDate d27 = LocalDate.of(2026, 12, 27);
			pdDaten(S2, d27);
			beobachtet(S3);
			LegendWertung.buchen("#LGA", "Anna", LegendRegeln.LIGA_2, HUNT_DEZ, Map.of(LocalDate.of(2026, 12, 22), 300),
					8, 0, false);
			DBUtil.executeUpdate("INSERT INTO legend_spieler (player_tag, name, liga, gesehen) VALUES ('#LGA', 'Anna', ?, now())",
					LegendRegeln.LIGA_2);
			if (trophyRolle != null) {
				mitglied("910000000000000601");
				mitRolle.add(mitglied("910000000000000602"));
			}
			setze("letzteErfolgreicheSuche", t("2026-12-28T05:30:00Z"));

			LegendWertung.perfectDayPruefen(t("2026-12-28T05:40:00Z"));
			// Im Trockenlauf wartet der Abschluss nicht auf die (nie eingetragene) Tagesrangliste.
			assertNotNull(LegendWertung.saisonAbschlussFaellig(t("2026-12-28T05:40:00Z"), true));
			LegendWertung.saisonAbschlussPruefen(t("2026-12-28T05:40:00Z"));
			LegendWertung.huntPruefen(t("2026-12-28T05:40:00Z"));
			LegendWertung.rollePruefen(t("2026-12-27T05:30:00Z"));

			assertTrue(pd.texte.isEmpty(), pd.alles());
			assertTrue(hunt.texte.isEmpty(), hunt.alles());
			assertTrue(rollenAenderungen.isEmpty(), rollenAenderungen.toString());
			assertFalse(LegendWertung.gemeldet("perfectday", "2026-12-27"), "Trockenlauf verbraucht keinen Anspruch");
			assertFalse(LegendWertung.gemeldet("perfectday-abschluss", String.valueOf(S2)));
			assertFalse(LegendWertung.gemeldet("trophyhunt", "2026-12"));
			assertNull(DBUtil.getValueFromSQL("SELECT player_tag FROM trophyhunt_sieger WHERE monat = '2026-12'",
					String.class), "Trockenlauf trägt keinen Sieger ein");
			assertEquals(0L, DBUtil.getValueFromSQL("SELECT count(*) FROM perfectday_sieger", Long.class));
		} finally {
			LegendWertung.TROCKEN = vorher;
		}
	}
}
