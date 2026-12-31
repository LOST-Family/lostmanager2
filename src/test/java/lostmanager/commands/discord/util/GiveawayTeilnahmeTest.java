package lostmanager.commands.discord.util;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import lostmanager.commands.discord.util.GiveawayTeilnahme.Ergebnis;
import lostmanager.commands.discord.util.GiveawayTeilnahme.Rollenstand;
import lostmanager.datawrapper.GiveawayRegel.Regeln;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.exceptions.ErrorResponseException;
import net.dv8tion.jda.api.requests.ErrorResponse;
import net.dv8tion.jda.api.requests.restaction.CacheRestAction;

/** Die eine Prüfstelle „darf teilnehmen“ – ohne Datenbank, ohne Discord. */
class GiveawayTeilnahmeTest {

	static final String U = "9200000000000000011";
	static final String R_ERLAUBT = "9200000000000000901";
	static final String R_GESPERRT = "9200000000000000902";
	static final String R_ANDERE = "9200000000000000903";

	/** Zählt Aufrufe; jeder Aufruf hier wäre bei Discord eine Abfrage. */
	static Function<String, Rollenstand> zaehlend(AtomicInteger z, Rollenstand stand) {
		return id -> {
			z.incrementAndGet();
			return stand;
		};
	}

	static Regeln regeln(Set<String> nutzer, Set<String> sperrRollen, Set<String> erlaubt) {
		return new Regeln(nutzer, sperrRollen, erlaubt, Set.of());
	}

	@Test
	void erlaubterNutzerOhneRolleUndOhneAbfrage() {
		AtomicInteger z = new AtomicInteger();
		Regeln r = new Regeln(Set.of(), Set.of(), Set.of(R_ERLAUBT), Set.of(U));
		assertEquals(Ergebnis.ERLAUBT, GiveawayTeilnahme.pruefe(r, U, zaehlend(z, Rollenstand.unbekannt())));
		assertEquals(0, z.get(), "ohne Rollensperre braucht er keine Rollen-Abfrage");
		String anderer = "9200000000000000012";
		assertEquals(Ergebnis.ERLAUBT, GiveawayTeilnahme.pruefe(r, anderer, id -> Rollenstand.mitglied(Set.of(R_ERLAUBT))),
				"Rolle ODER Nutzer");
		assertEquals(Ergebnis.NICHT_ERLAUBT, GiveawayTeilnahme.pruefe(r, anderer, id -> Rollenstand.mitglied(Set.of())));
	}

	@Test
	void nurErlaubteNutzerFragtNieRollenAb() {
		AtomicInteger z = new AtomicInteger();
		Regeln r = new Regeln(Set.of(), Set.of(), Set.of(), Set.of(U));
		assertFalse(r.leer());
		assertEquals(Ergebnis.ERLAUBT, GiveawayTeilnahme.pruefe(r, U, zaehlend(z, Rollenstand.unbekannt())));
		assertEquals(Ergebnis.NICHT_ERLAUBT, GiveawayTeilnahme.pruefe(r, "9200000000000000012", zaehlend(z, Rollenstand.unbekannt())));
		assertEquals(0, z.get());
	}

	@Test
	void sperreSchlaegtErlaubtenNutzer() {
		Regeln nutzer = new Regeln(Set.of(U), Set.of(), Set.of(), Set.of(U));
		assertEquals(Ergebnis.GESPERRT, GiveawayTeilnahme.pruefe(nutzer, U, id -> Rollenstand.mitglied(Set.of())));
		Regeln rolle = new Regeln(Set.of(), Set.of(R_GESPERRT), Set.of(), Set.of(U));
		assertEquals(Ergebnis.GESPERRT, GiveawayTeilnahme.pruefe(rolle, U, id -> Rollenstand.mitglied(Set.of(R_GESPERRT))));
		assertEquals(Ergebnis.ERLAUBT, GiveawayTeilnahme.pruefe(rolle, U, id -> Rollenstand.mitglied(Set.of(R_ANDERE))));
		assertEquals(Ergebnis.UNBEKANNT, GiveawayTeilnahme.pruefe(rolle, U, id -> Rollenstand.unbekannt()),
				"mit Rollensperre müssen die Rollen bekannt sein");
	}

	@Test
	void ohneRegelnErlaubtUndFragtNichtsNach() {
		AtomicInteger z = new AtomicInteger();
		assertEquals(Ergebnis.ERLAUBT, GiveawayTeilnahme.pruefe(Regeln.KEINE, U, zaehlend(z, Rollenstand.unbekannt())));
		assertEquals(0, z.get(), "alte Giveaways: keine Rollen-Abfrage");
	}

	@Test
	void ohneRegelnDarfAuchWerDenServerVerlassenHat() {
		assertEquals(Ergebnis.ERLAUBT, GiveawayTeilnahme.pruefe(Regeln.KEINE, U, id -> Rollenstand.keinMitglied()));
	}

	@Test
	void regelnNichtLadbarIstNieErlaubt() {
		assertEquals(Ergebnis.UNBEKANNT, GiveawayTeilnahme.pruefe(null, U, id -> Rollenstand.mitglied(Set.of())));
	}

	@Test
	void nutzerSperreOhneRollenAbfrage() {
		AtomicInteger z = new AtomicInteger();
		Regeln r = regeln(Set.of(U), Set.of(), Set.of(R_ERLAUBT));
		assertEquals(Ergebnis.GESPERRT,
				GiveawayTeilnahme.pruefe(r, U, zaehlend(z, Rollenstand.mitglied(Set.of(R_ERLAUBT)))));
		assertEquals(0, z.get());
	}

	@Test
	void nurNutzerSperrenBrauchenKeineMitgliedschaft() {
		AtomicInteger z = new AtomicInteger();
		Regeln r = regeln(Set.of("9200000000000000099"), Set.of(), Set.of());
		assertEquals(Ergebnis.ERLAUBT, GiveawayTeilnahme.pruefe(r, U, zaehlend(z, Rollenstand.keinMitglied())));
		assertEquals(0, z.get());
	}

	@Test
	void rollenSperre() {
		Regeln r = regeln(Set.of(), Set.of(R_GESPERRT), Set.of());
		assertEquals(Ergebnis.GESPERRT,
				GiveawayTeilnahme.pruefe(r, U, id -> Rollenstand.mitglied(Set.of(R_ANDERE, R_GESPERRT))));
		assertEquals(Ergebnis.ERLAUBT, GiveawayTeilnahme.pruefe(r, U, id -> Rollenstand.mitglied(Set.of(R_ANDERE))));
	}

	@Test
	void erlaubtListe() {
		Regeln r = regeln(Set.of(), Set.of(), Set.of(R_ERLAUBT, R_ANDERE));
		assertEquals(Ergebnis.ERLAUBT, GiveawayTeilnahme.pruefe(r, U, id -> Rollenstand.mitglied(Set.of(R_ANDERE))),
				"eine der Rollen reicht");
		assertEquals(Ergebnis.NICHT_ERLAUBT, GiveawayTeilnahme.pruefe(r, U, id -> Rollenstand.mitglied(Set.of())));
	}

	@Test
	void sperreSchlaegtErlaubnis() {
		Regeln r = regeln(Set.of(), Set.of(R_GESPERRT), Set.of(R_ERLAUBT));
		assertEquals(Ergebnis.GESPERRT,
				GiveawayTeilnahme.pruefe(r, U, id -> Rollenstand.mitglied(Set.of(R_ERLAUBT, R_GESPERRT))));
		// dieselbe Rolle auf beiden Listen
		Regeln beide = regeln(Set.of(), Set.of(R_ERLAUBT), Set.of(R_ERLAUBT));
		assertEquals(Ergebnis.GESPERRT, GiveawayTeilnahme.pruefe(beide, U, id -> Rollenstand.mitglied(Set.of(R_ERLAUBT))));
		// Nutzersperre trotz erlaubter Rolle
		Regeln nutzer = regeln(Set.of(U), Set.of(), Set.of(R_ERLAUBT));
		assertEquals(Ergebnis.GESPERRT,
				GiveawayTeilnahme.pruefe(nutzer, U, id -> Rollenstand.mitglied(Set.of(R_ERLAUBT))));
	}

	@Test
	void keinMitgliedUndUnbekanntBeiRollenregeln() {
		Regeln r = regeln(Set.of(), Set.of(R_GESPERRT), Set.of());
		assertEquals(Ergebnis.KEIN_MITGLIED, GiveawayTeilnahme.pruefe(r, U, id -> Rollenstand.keinMitglied()));
		assertEquals(Ergebnis.UNBEKANNT, GiveawayTeilnahme.pruefe(r, U, id -> Rollenstand.unbekannt()));
		assertEquals(Ergebnis.UNBEKANNT, GiveawayTeilnahme.pruefe(r, U, id -> null));
		assertFalse(Ergebnis.UNBEKANNT.darf());
		assertFalse(Ergebnis.KEIN_MITGLIED.darf());
	}

	@Test
	void pruefeAlleBehaeltReihenfolgeUndTrennt() {
		Regeln r = regeln(Set.of("2"), Set.of(), Set.of(R_ERLAUBT));
		Map<String, Rollenstand> stand = Map.of("1", Rollenstand.mitglied(Set.of(R_ERLAUBT)), "3",
				Rollenstand.mitglied(Set.of()), "4", Rollenstand.keinMitglied(), "5",
				Rollenstand.mitglied(Set.of(R_ERLAUBT)), "6", Rollenstand.unbekannt());
		Map<String, Ergebnis> erg = GiveawayTeilnahme.pruefeAlle(r, List.of("5", "1", "2", "3", "4", "6"), stand::get);
		assertEquals(List.of("5", "1"), GiveawayTeilnahme.berechtigte(erg));
		assertEquals(List.of("6"), GiveawayTeilnahme.mit(erg, Ergebnis.UNBEKANNT));
		assertEquals(Ergebnis.GESPERRT, erg.get("2"));
		assertEquals(Ergebnis.NICHT_ERLAUBT, erg.get("3"));
		assertEquals(Ergebnis.KEIN_MITGLIED, erg.get("4"));
	}

	// ----------------------------------------------------------- Rollen aus Discord

	static Member mitglied(String id, String... rollen) {
		Member m = mock(Member.class);
		when(m.getId()).thenReturn(id);
		List<Role> l = new java.util.ArrayList<>();
		for (String r : rollen) {
			Role role = mock(Role.class);
			when(role.getId()).thenReturn(r);
			l.add(role);
		}
		when(m.getRoles()).thenReturn(l);
		return m;
	}

	@SuppressWarnings("unchecked")
	static Guild guildMit(Member imCache, CompletableFuture<Member> rest) {
		Guild g = mock(Guild.class);
		when(g.getMemberById(any(String.class))).thenReturn(imCache);
		CacheRestAction<Member> a = mock(CacheRestAction.class);
		when(a.submit()).thenReturn(rest);
		when(g.retrieveMemberById(any(String.class))).thenReturn(a);
		return g;
	}

	static ErrorResponseException fehler(ErrorResponse art) {
		ErrorResponseException e = mock(ErrorResponseException.class);
		when(e.getErrorResponse()).thenReturn(art);
		return e;
	}

	@Test
	void ausDiscordZwischenspeicher() {
		Guild g = guildMit(mitglied(U, R_ERLAUBT), CompletableFuture.failedFuture(new RuntimeException("nie gefragt")));
		Rollenstand s = GiveawayTeilnahme.ausDiscord(g, U);
		assertEquals(Rollenstand.Status.MITGLIED, s.status());
		assertEquals(Set.of(R_ERLAUBT), s.rollen());
	}

	@Test
	void ausDiscordRestAbfrage() {
		Guild g = guildMit(null, CompletableFuture.completedFuture(mitglied(U, R_GESPERRT)));
		assertEquals(Set.of(R_GESPERRT), GiveawayTeilnahme.ausDiscord(g, U).rollen());
	}

	@Test
	void ausDiscordUnknownMemberHeisstKeinMitglied() {
		Guild g = guildMit(null, CompletableFuture.failedFuture(fehler(ErrorResponse.UNKNOWN_MEMBER)));
		assertEquals(Rollenstand.Status.KEIN_MITGLIED, GiveawayTeilnahme.ausDiscord(g, U).status());
		Guild g2 = guildMit(null, CompletableFuture.failedFuture(fehler(ErrorResponse.UNKNOWN_USER)));
		assertEquals(Rollenstand.Status.KEIN_MITGLIED, GiveawayTeilnahme.ausDiscord(g2, U).status());
	}

	@Test
	void ausDiscordAndereFehlerSindUnbekannt() {
		Guild g = guildMit(null, CompletableFuture.failedFuture(fehler(ErrorResponse.SERVER_ERROR)));
		assertEquals(Rollenstand.Status.UNBEKANNT, GiveawayTeilnahme.ausDiscord(g, U).status());
		Guild g2 = guildMit(null, CompletableFuture.failedFuture(new java.io.UncheckedIOException(new java.io.IOException("weg"))));
		assertEquals(Rollenstand.Status.UNBEKANNT, GiveawayTeilnahme.ausDiscord(g2, U).status());
		assertEquals(Rollenstand.Status.UNBEKANNT, GiveawayTeilnahme.ausDiscord(null, U).status(), "Server weg");
	}

	@Test
	void ausDiscordZeitueberschreitungIstUnbekannt() {
		long vorher = GiveawayTeilnahme.abfrageSekunden;
		GiveawayTeilnahme.abfrageSekunden = 1;
		try {
			Guild g = guildMit(null, new CompletableFuture<>()); // kommt nie
			long t = System.currentTimeMillis();
			assertEquals(Rollenstand.Status.UNBEKANNT, GiveawayTeilnahme.ausDiscord(g, U).status());
			assertTrue(System.currentTimeMillis() - t < 5000);
		} finally {
			GiveawayTeilnahme.abfrageSekunden = vorher;
		}
	}
}
