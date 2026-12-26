package lostmanager.util;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.annotation.Nonnull;

import lostmanager.Bot;
import lostmanager.dbutil.DBUtil;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.events.guild.member.GuildMemberJoinEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;

/**
 * Wer schon verknüpft ist und LOST Family beitritt, bekommt Rolle und Spitznamen wie nach
 * {@code /verify} – ohne den Befehl noch einmal auszuführen (Auftrag ticket-verify,
 * 26.12.2026: Bewerber für das F2P-Projekt verifizieren sich im Ticket auf dem
 * Bewerbungsserver und kommen erst danach auf LOST Family).
 *
 * <ul>
 * <li>Nur auf {@code Bot.guild_id} und nur beim Beitritt – bestehende Mitglieder fasst das nie an.</li>
 * <li>Nur die Rolle {@code Bot.verified_roleid}; keine Clan-, Mitglieds- oder Aufnahmerolle
 * (die vergeben weiter {@code /addmember} und die Vize).</li>
 * <li>Spitzname = Name des Accounts wie bei {@code /verify}; bei mehreren Accounts der mit dem
 * höchsten Rathaus (bei Gleichstand nach Tag), weil {@code players} kein Verknüpfungsdatum kennt.</li>
 * </ul>
 */
public class BeitrittVerknuepft extends ListenerAdapter {

	private static final ExecutorService ARBEIT = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "beitritt-verknuepft");
		t.setDaemon(true);
		return t;
	});

	/** Was beim Beitritt geschah – für Journal und Tests. */
	public enum Ergebnis {
		ANDERER_SERVER, BOT, KEINE_ROLLE_KONFIGURIERT, SCHON_VERIFIZIERT, NICHT_VERKNUEPFT, VERIFIZIERT
	}

	@Override
	public void onGuildMemberJoin(@Nonnull GuildMemberJoinEvent event) {
		final Guild guild = event.getGuild();
		final Member member = event.getMember();
		ARBEIT.execute(() -> {
			try {
				bearbeiten(guild, member);
			} catch (Throwable t) {
				System.err.println("Beitritt " + member.getId() + ": Verknüpfung nicht geprüft (" + t + ")");
			}
		});
	}

	public static Ergebnis bearbeiten(Guild guild, Member member) {
		if (guild == null || Bot.guild_id == null || !Bot.guild_id.equals(guild.getId())) {
			return Ergebnis.ANDERER_SERVER;
		}
		if (member.getUser().isBot()) {
			return Ergebnis.BOT;
		}
		final Role verified = Bot.verified_roleid == null || Bot.verified_roleid.isBlank() ? null
				: guild.getRoleById(Bot.verified_roleid);
		if (verified == null) {
			return Ergebnis.KEINE_ROLLE_KONFIGURIERT;
		}
		if (member.getRoles().contains(verified)) {
			return Ergebnis.SCHON_VERIFIZIERT;
		}
		final List<String> namen = DBUtil.getArrayListFromSQL(
				"SELECT name FROM players WHERE discord_id = ? ORDER BY townhall DESC NULLS LAST, coc_tag", String.class,
				member.getId());
		if (namen == null || namen.isEmpty()) {
			return Ergebnis.NICHT_VERKNUEPFT;
		}
		guild.addRoleToMember(member, verified).queue(null,
				e -> System.err.println("Beitritt " + member.getId() + ": Verified nicht vergeben (" + e.getMessage() + ")"));
		final String name = namen.get(0);
		if (name != null && !name.isBlank()) {
			member.modifyNickname(name.length() > 32 ? name.substring(0, 32) : name).queue(null,
					e -> System.err.println("Beitritt " + member.getId() + ": Spitzname nicht gesetzt (" + e.getMessage() + ")"));
		}
		System.out.println("Beitritt " + member.getId() + ": schon verknüpft (" + namen.size()
				+ " Account(s)) → Verified + Spitzname");
		return Ergebnis.VERIFIZIERT;
	}
}
