package lostmanager.util;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;

import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.entities.channel.concrete.ThreadChannel;
import net.dv8tion.jda.api.entities.channel.middleman.GuildChannel;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import net.dv8tion.jda.api.entities.channel.unions.IThreadContainerUnion;
import net.dv8tion.jda.api.entities.channel.unions.MessageChannelUnion;
import net.dv8tion.jda.api.events.message.MessageReceivedEvent;
import net.dv8tion.jda.api.requests.restaction.AuditableRestAction;
import net.dv8tion.jda.api.requests.restaction.CacheRestAction;
import net.dv8tion.jda.api.requests.restaction.pagination.MessagePaginationAction;
import net.dv8tion.jda.api.utils.TimeUtil;
import net.dv8tion.jda.api.utils.cache.SortedSnowflakeCacheView;

/**
 * Phishing-Falle (11.12.2026, zweite Testrunde): wann sie auslöst, wen sie verschont und
 * was die serverweite Säuberung zählt. Nur Mockito-Attrappen, kein Request verlässt den Test.
 */
class PhishTrapFalleTest {

	/** Fallenkanal wie in PhishTrap: PHISH_TRAP_CHANNEL_ID, sonst der feste Standard. */
	static final String FALLE = System.getenv("PHISH_TRAP_CHANNEL_ID") != null
			&& !System.getenv("PHISH_TRAP_CHANNEL_ID").isEmpty() ? System.getenv("PHISH_TRAP_CHANNEL_ID")
					: "1543271724051595396";

	/** Jeder Test bekommt eigene Nutzer-IDs – die Abklingsperre ist statisch. */
	static final AtomicLong NAECHSTE_ID = new AtomicLong(9200000000000000000L);

	Guild guild;
	Member self;
	final List<GuildChannel> kanaele = new ArrayList<>();
	final List<ThreadChannel> threads = new ArrayList<>();

	@SuppressWarnings("unchecked")
	@BeforeEach
	void aufbau() {
		guild = mock(Guild.class);
		self = mock(Member.class);
		when(guild.getSelfMember()).thenReturn(self);
		when(self.hasPermission(Permission.MODERATE_MEMBERS)).thenReturn(true);
		when(self.canInteract(any(Member.class))).thenReturn(true);
		when(guild.getChannels()).thenReturn(kanaele);
		SortedSnowflakeCacheView<ThreadChannel> cache = mock(SortedSnowflakeCacheView.class);
		when(cache.iterator()).thenAnswer(i -> new ArrayList<>(threads).iterator());
		when(guild.getThreadChannelCache()).thenReturn(cache);
	}

	// ---------------------------------------------------------------- Attrappen

	static Message nachricht(long autor, OffsetDateTime wann) {
		Message m = mock(Message.class);
		User u = mock(User.class);
		when(u.getIdLong()).thenReturn(autor);
		when(m.getAuthor()).thenReturn(u);
		when(m.getTimeCreated()).thenReturn(wann);
		return m;
	}

	/** Kanal mit Verlauf (neueste zuerst); takeUntilAsync hält an wie JDA (Treffer nicht mitgenommen). */
	GuildMessageChannel kanal(long id, boolean rechte, long letzteNachricht, List<Message> verlauf,
			List<CompletableFuture<Void>> loeschErgebnis) {
		GuildMessageChannel k = mock(TextChannel.class);
		when(k.getIdLong()).thenReturn(id);
		when(k.getName()).thenReturn("kanal-" + id);
		when(k.getLatestMessageIdLong()).thenReturn(letzteNachricht);
		when(self.hasPermission(eq(k), eq(Permission.VIEW_CHANNEL), eq(Permission.MESSAGE_HISTORY),
				eq(Permission.MESSAGE_MANAGE))).thenReturn(rechte);
		MessagePaginationAction verlaufAktion = mock(MessagePaginationAction.class);
		when(verlaufAktion.takeUntilAsync(anyInt(), any())).thenAnswer(i -> {
			int grenze = i.getArgument(0);
			@SuppressWarnings("unchecked")
			Predicate<Message> halt = i.getArgument(1);
			List<Message> genommen = new ArrayList<>();
			for (Message m : verlauf) {
				if (genommen.size() >= grenze || halt.test(m))
					break;
				genommen.add(m);
			}
			return CompletableFuture.completedFuture(genommen);
		});
		when(k.getIterableHistory()).thenReturn(verlaufAktion);
		when(k.purgeMessages(anyList())).thenReturn(loeschErgebnis);
		return k;
	}

	static long jetztSnowflake() {
		return TimeUtil.getDiscordTimestamp(System.currentTimeMillis());
	}

	static OffsetDateTime vorMinuten(long min) {
		return OffsetDateTime.now().minusMinutes(min);
	}

	// ---------------------------------------------------- purgeRecentMessages

	@Test
	void loeschtNurNachrichtenDesAccountsImFenster() throws Exception {
		long spammer = NAECHSTE_ID.incrementAndGet();
		long anderer = NAECHSTE_ID.incrementAndGet();
		Message s1 = nachricht(spammer, vorMinuten(1));
		Message fremd = nachricht(anderer, vorMinuten(2));
		Message s2 = nachricht(spammer, vorMinuten(29));
		Message alt = nachricht(spammer, vorMinuten(31)); // außerhalb des Fensters
		List<CompletableFuture<Void>> ok = List.of(CompletableFuture.completedFuture(null));
		GuildMessageChannel k = kanal(1, true, jetztSnowflake(), List.of(s1, fremd, s2, alt), ok);
		kanaele.add(k);

		PhishTrap.SweepResult r = PhishTrap.purgeRecentMessages(guild, spammer, "Probe").get(2, TimeUnit.SECONDS);

		assertEquals(new PhishTrap.SweepResult(2, 0, 0), r);
		verify(k).purgeMessages(List.of(s1, s2));
	}

	@Test
	void kanaeleOhneRechteWerdenGezaehltUndNichtGelesen() throws Exception {
		long spammer = NAECHSTE_ID.incrementAndGet();
		GuildMessageChannel ohne = kanal(1, false, jetztSnowflake(), List.of(nachricht(spammer, vorMinuten(1))),
				List.of());
		GuildMessageChannel mit = kanal(2, true, jetztSnowflake(), List.of(nachricht(spammer, vorMinuten(1))),
				List.of(CompletableFuture.completedFuture(null)));
		kanaele.add(ohne);
		kanaele.add(mit);

		PhishTrap.SweepResult r = PhishTrap.purgeRecentMessages(guild, spammer, "Probe").get(2, TimeUnit.SECONDS);

		assertEquals(new PhishTrap.SweepResult(1, 0, 1), r);
		verify(ohne, never()).getIterableHistory();
		verify(ohne, never()).purgeMessages(anyList());
	}

	@Test
	void stilleKanaeleKostenKeinenRequest() throws Exception {
		long spammer = NAECHSTE_ID.incrementAndGet();
		long vorEinerStunde = TimeUtil.getDiscordTimestamp(System.currentTimeMillis() - Duration.ofHours(1).toMillis());
		GuildMessageChannel still = kanal(1, true, vorEinerStunde, List.of(), List.of());
		// 0 = unbekannt (nichts im Cache) – dann wird gelesen
		GuildMessageChannel unbekannt = kanal(2, true, 0, List.of(), List.of());
		kanaele.add(still);
		kanaele.add(unbekannt);

		assertEquals(new PhishTrap.SweepResult(0, 0, 0),
				PhishTrap.purgeRecentMessages(guild, spammer, "Probe").get(2, TimeUnit.SECONDS));
		verify(still, never()).getIterableHistory();
		verify(unbekannt).getIterableHistory();
		verify(unbekannt, never()).purgeMessages(anyList());
	}

	@Test
	void fehlgeschlagenesLoeschenZaehltAlsFehlschlag() throws Exception {
		long spammer = NAECHSTE_ID.incrementAndGet();
		GuildMessageChannel k = kanal(1, true, jetztSnowflake(),
				List.of(nachricht(spammer, vorMinuten(1)), nachricht(spammer, vorMinuten(2))),
				List.of(CompletableFuture.failedFuture(new RuntimeException("Missing Permissions"))));
		GuildMessageChannel gut = kanal(2, true, jetztSnowflake(), List.of(nachricht(spammer, vorMinuten(3))),
				List.of(CompletableFuture.completedFuture(null)));
		kanaele.add(k);
		kanaele.add(gut);

		assertEquals(new PhishTrap.SweepResult(1, 2, 0),
				PhishTrap.purgeRecentMessages(guild, spammer, "Probe").get(2, TimeUnit.SECONDS));
	}

	@Test
	void lesefehlerEinesKanalsHaeltDieSaeuberungNichtAuf() throws Exception {
		long spammer = NAECHSTE_ID.incrementAndGet();
		GuildMessageChannel kaputt = kanal(1, true, jetztSnowflake(), List.of(), List.of());
		MessagePaginationAction wirft = mock(MessagePaginationAction.class);
		when(wirft.takeUntilAsync(anyInt(), any()))
				.thenReturn(CompletableFuture.failedFuture(new RuntimeException("Unknown Channel")));
		when(kaputt.getIterableHistory()).thenReturn(wirft);
		GuildMessageChannel gut = kanal(2, true, jetztSnowflake(), List.of(nachricht(spammer, vorMinuten(1))),
				List.of(CompletableFuture.completedFuture(null)));
		kanaele.add(kaputt);
		kanaele.add(gut);

		assertEquals(new PhishTrap.SweepResult(1, 0, 0),
				PhishTrap.purgeRecentMessages(guild, spammer, "Probe").get(2, TimeUnit.SECONDS));
	}

	@Test
	void threadsWerdenMitGesaeubertUndNichtDoppelt() throws Exception {
		long spammer = NAECHSTE_ID.incrementAndGet();
		Message imThread = nachricht(spammer, vorMinuten(1));
		ThreadChannel thread = mock(ThreadChannel.class);
		when(thread.getIdLong()).thenReturn(5L);
		when(thread.getName()).thenReturn("thread");
		when(thread.getLatestMessageIdLong()).thenReturn(jetztSnowflake());
		when(self.hasPermission(eq(thread), eq(Permission.VIEW_CHANNEL), eq(Permission.MESSAGE_HISTORY),
				eq(Permission.MESSAGE_MANAGE))).thenReturn(true);
		MessagePaginationAction verlauf = mock(MessagePaginationAction.class);
		when(verlauf.takeUntilAsync(anyInt(), any())).thenReturn(CompletableFuture.completedFuture(List.of(imThread)));
		when(thread.getIterableHistory()).thenReturn(verlauf);
		when(thread.purgeMessages(anyList())).thenReturn(List.of(CompletableFuture.completedFuture(null)));
		// derselbe Thread steht (wie bei JDA möglich) in beiden Listen
		kanaele.add(thread);
		threads.add(thread);

		assertEquals(new PhishTrap.SweepResult(1, 0, 0),
				PhishTrap.purgeRecentMessages(guild, spammer, "Probe").get(2, TimeUnit.SECONDS));
		verify(thread, times(1)).purgeMessages(anyList());
	}

	@Test
	void leererServerLiefertNull() throws Exception {
		assertEquals(new PhishTrap.SweepResult(0, 0, 0),
				PhishTrap.purgeRecentMessages(guild, NAECHSTE_ID.incrementAndGet(), "Probe").get(2, TimeUnit.SECONDS));
	}

	// ------------------------------------------------------------- Auslösen

	/** Ereignis einer Nachricht im Kanal {@code kanalId}; {@code eltern} != null macht ihn zum Thread. */
	@SuppressWarnings("unchecked")
	MessageReceivedEvent ereignis(long autor, String kanalId, String eltern, boolean bot, boolean webhook,
			Member mitglied) {
		MessageReceivedEvent ev = mock(MessageReceivedEvent.class);
		when(ev.isFromGuild()).thenReturn(true);
		MessageChannelUnion k;
		if (eltern != null) {
			k = mock(MessageChannelUnion.class, withSettings().extraInterfaces(ThreadChannel.class));
			IThreadContainerUnion e = mock(IThreadContainerUnion.class);
			when(e.getId()).thenReturn(eltern);
			when(((ThreadChannel) k).getParentChannel()).thenReturn(e);
		} else {
			k = mock(MessageChannelUnion.class);
		}
		when(k.getId()).thenReturn(kanalId);
		when(ev.getChannel()).thenReturn(k);
		User u = mock(User.class);
		when(u.getIdLong()).thenReturn(autor);
		when(u.getName()).thenReturn("spammer" + autor);
		when(u.isBot()).thenReturn(bot);
		when(ev.getAuthor()).thenReturn(u);
		when(ev.isWebhookMessage()).thenReturn(webhook);
		when(ev.getGuild()).thenReturn(guild);
		when(ev.getMember()).thenReturn(mitglied);
		Message m = mock(Message.class);
		AuditableRestAction<Void> loeschen = mock(AuditableRestAction.class);
		when(m.delete()).thenReturn(loeschen);
		when(ev.getMessage()).thenReturn(m);
		return ev;
	}

	@SuppressWarnings("unchecked")
	Member mitglied(String name) {
		Member m = mock(Member.class);
		when(m.getGuild()).thenReturn(guild);
		User u = mock(User.class);
		when(u.getName()).thenReturn(name);
		when(m.getUser()).thenReturn(u);
		AuditableRestAction<Void> to = mock(AuditableRestAction.class, Answers.RETURNS_SELF);
		when(m.timeoutFor(any(Duration.class))).thenReturn(to);
		return m;
	}

	@Test
	void nachrichtImFallenkanalStummtUndSaeubert() {
		long id = NAECHSTE_ID.incrementAndGet();
		Member m = mitglied("opfer");
		new PhishTrap().onMessageReceived(ereignis(id, FALLE, null, false, false, m));
		verify(m).timeoutFor(PhishTrap.TIMEOUT_DURATION);
		verify(guild).getChannels(); // Säuberung gestartet
	}

	@Test
	void threadUnterDerFalleLoestAuchAus() {
		long id = NAECHSTE_ID.incrementAndGet();
		Member m = mitglied("opfer");
		new PhishTrap().onMessageReceived(ereignis(id, "123", FALLE, false, false, m));
		verify(m).timeoutFor(PhishTrap.TIMEOUT_DURATION);
	}

	@Test
	void andererKanalUndFremderThreadLassenInRuhe() {
		Member m = mitglied("harmlos");
		new PhishTrap().onMessageReceived(ereignis(NAECHSTE_ID.incrementAndGet(), "123", null, false, false, m));
		new PhishTrap().onMessageReceived(ereignis(NAECHSTE_ID.incrementAndGet(), "124", "999", false, false, m));
		verify(m, never()).timeoutFor(any(Duration.class));
		verify(guild, never()).getChannels();
	}

	@Test
	void botsWebhooksUndDmsLoesenNichtAus() {
		Member m = mitglied("bot");
		new PhishTrap().onMessageReceived(ereignis(NAECHSTE_ID.incrementAndGet(), FALLE, null, true, false, m));
		new PhishTrap().onMessageReceived(ereignis(NAECHSTE_ID.incrementAndGet(), FALLE, null, false, true, m));
		MessageReceivedEvent dm = ereignis(NAECHSTE_ID.incrementAndGet(), FALLE, null, false, false, m);
		when(dm.isFromGuild()).thenReturn(false);
		new PhishTrap().onMessageReceived(dm);
		verify(m, never()).timeoutFor(any(Duration.class));
		verify(guild, never()).getChannels();
	}

	@Test
	void zweiteNachrichtKurzDanachWirdNurGeloescht() {
		long id = NAECHSTE_ID.incrementAndGet();
		Member m = mitglied("schnell");
		new PhishTrap().onMessageReceived(ereignis(id, FALLE, null, false, false, m));
		MessageReceivedEvent zweite = ereignis(id, FALLE, null, false, false, m);
		new PhishTrap().onMessageReceived(zweite);
		verify(m, times(1)).timeoutFor(any(Duration.class));
		verify(guild, times(1)).getChannels();
		verify(zweite.getMessage()).delete();
	}

	@Test
	void gleichzeitigeNachrichtenStartenGenauEineSaeuberung() throws Exception {
		long id = NAECHSTE_ID.incrementAndGet();
		Member m = mitglied("parallel");
		List<MessageReceivedEvent> evs = new ArrayList<>();
		for (int i = 0; i < 16; i++)
			evs.add(ereignis(id, FALLE, null, false, false, m));
		PhishTrap falle = new PhishTrap();
		java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
		List<Thread> ts = new ArrayList<>();
		for (MessageReceivedEvent ev : evs) {
			Thread t = new Thread(() -> {
				try {
					start.await();
				} catch (InterruptedException e) {
					return;
				}
				falle.onMessageReceived(ev);
			});
			t.start();
			ts.add(t);
		}
		start.countDown();
		for (Thread t : ts)
			t.join(5000);
		verify(m, times(1)).timeoutFor(any(Duration.class));
		verify(guild, times(1)).getChannels();
		long geloescht = evs.stream().filter(ev -> mockingDetails(ev.getMessage()).getInvocations().stream()
				.anyMatch(inv -> inv.getMethod().getName().equals("delete"))).count();
		assertEquals(15, geloescht, "alle außer der ersten werden direkt gelöscht");
	}

	@Test
	void andererAccountWirdTrotzSperreDesErstenBehandelt() {
		Member a = mitglied("a");
		Member b = mitglied("b");
		new PhishTrap().onMessageReceived(ereignis(NAECHSTE_ID.incrementAndGet(), FALLE, null, false, false, a));
		new PhishTrap().onMessageReceived(ereignis(NAECHSTE_ID.incrementAndGet(), FALLE, null, false, false, b));
		verify(a).timeoutFor(any(Duration.class));
		verify(b).timeoutFor(any(Duration.class));
	}

	@SuppressWarnings("unchecked")
	@Test
	void ohneMitgliedImEreignisWirdEsNachgeladen() {
		long id = NAECHSTE_ID.incrementAndGet();
		Member m = mitglied("nachgeladen");
		CacheRestAction<Member> laden = mock(CacheRestAction.class);
		doAnswer(i -> {
			((java.util.function.Consumer<Member>) i.getArgument(0)).accept(m);
			return null;
		}).when(laden).queue(any(), any());
		when(guild.retrieveMemberById(id)).thenReturn(laden);
		new PhishTrap().onMessageReceived(ereignis(id, FALLE, null, false, false, null));
		verify(m).timeoutFor(PhishTrap.TIMEOUT_DURATION);
	}

	@Test
	void hoehergestellteWerdenNichtGestummtAberGesaeubert() {
		long id = NAECHSTE_ID.incrementAndGet();
		Member admin = mitglied("admin");
		when(self.canInteract(admin)).thenReturn(false);
		new PhishTrap().onMessageReceived(ereignis(id, FALLE, null, false, false, admin));
		verify(admin, never()).timeoutFor(any(Duration.class));
		verify(guild).getChannels();
	}

	@SuppressWarnings("unchecked")
	@Test
	void timeoutMeldetFehlschlagDesRequests() throws Exception {
		Member m = mitglied("x");
		AuditableRestAction<Void> to = mock(AuditableRestAction.class, Answers.RETURNS_SELF);
		doAnswer(i -> {
			((java.util.function.Consumer<Throwable>) i.getArgument(1)).accept(new RuntimeException("50013"));
			return null;
		}).when(to).queue(any(), any());
		when(m.timeoutFor(any(Duration.class))).thenReturn(to);
		assertFalse(PhishTrap.timeout(m, "Grund", "Probe").get(1, TimeUnit.SECONDS));
	}

	@SuppressWarnings("unchecked")
	@Test
	void timeoutKapptDenAuditGrundAuf512() throws Exception {
		Member m = mitglied("x");
		AuditableRestAction<Void> to = mock(AuditableRestAction.class, Answers.RETURNS_SELF);
		doAnswer(i -> {
			((java.util.function.Consumer<Void>) i.getArgument(0)).accept(null);
			return null;
		}).when(to).queue(any(), any());
		when(m.timeoutFor(any(Duration.class))).thenReturn(to);
		assertTrue(PhishTrap.timeout(m, "g".repeat(600), "Probe").get(1, TimeUnit.SECONDS));
		verify(to).reason("g".repeat(512));
	}
}
