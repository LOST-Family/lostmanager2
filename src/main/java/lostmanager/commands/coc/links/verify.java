package lostmanager.commands.coc.links;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import lostmanager.Bot;
import lostmanager.util.MessageUtil;
import lostmanager.verwaltung.Verknuepfung;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;

public class verify extends ListenerAdapter {

	private static final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();

	@SuppressWarnings("null")
	@Override
	public void onSlashCommandInteraction(SlashCommandInteractionEvent event) {
		if (!event.getName().equals("verify"))
			return;
		event.deferReply().queue();

		new Thread(() -> {
			String title = "Verifizierung";

			OptionMapping tagOption = event.getOption("tag");
			OptionMapping apitokenoption = event.getOption("apitoken");

			if (tagOption == null || apitokenoption == null) {
				event.getHook().editOriginalEmbeds(
						MessageUtil.buildEmbed(title, "Beide Parameter sind erforderlich!", MessageUtil.EmbedType.ERROR))
						.queue(sentMessage -> {
							scheduler.schedule(() -> {
								sentMessage.delete().queue(null, e -> {});
							}, 120, TimeUnit.SECONDS);
						});
				return;
			}

			// Prüfen und Verknüpfen: eine Logik mit dem Ticket-Bot-Weg (Verknuepfung, 26.12.2026).
			String userid = event.getUser().getId();
			Verknuepfung.Antwort a = Verknuepfung.pruefeUndVerknuepfe(tagOption.getAsString(),
					apitokenoption.getAsString(), userid);
			String tag = a.tag();
			String desc;
			MessageUtil.EmbedType typ = MessageUtil.EmbedType.ERROR;
			switch (a.ergebnis()) {
				case VERKNUEPFT -> {
					desc = "Der Spieler " + MessageUtil.unformat(a.name() + " (" + tag + ")")
							+ " wurde erfolgreich mit dem User <@" + userid + "> verknüpft.";
					typ = MessageUtil.EmbedType.SUCCESS;
					if (a.anzahlKonten() == 1) {
						Member member = event.getGuild().getMemberById(userid);
						if (member != null) {
							member.modifyNickname(a.name()).queue(null, e -> {});
							Role verified = Bot.verified_roleid == null ? null
									: event.getGuild().getRoleById(Bot.verified_roleid);
							if (verified != null && !member.getRoles().contains(verified))
								event.getGuild().addRoleToMember(member, verified).queue();
						}
					}
				}
				case SCHON_DEINER, ANDERER -> {
					String linkeduserid = a.ergebnis() == Verknuepfung.Ergebnis.SCHON_DEINER ? userid
							: a.verknuepftMit();
					desc = "Der Spieler " + MessageUtil.unformat(a.name() + " (" + tag + ")") + " ist bereits mit <@"
							+ linkeduserid + "> verknüpft. Bitte einen Vize-Anführer, den Account zu entlinken.";
				}
				case TOKEN_FALSCH -> desc = "Der API-Token passt nicht zu dem Account.";
				case TAG_UNBEKANNT -> desc = "Der Spieler mit dem Tag " + MessageUtil.unformat(tag) + " existiert nicht.";
				case API_GESTOERT -> desc = "Die Clash-of-Clans-API antwortet gerade nicht (Wartung?). Bitte versuche es gleich noch einmal.";
				default -> desc = "Das hat gerade nicht geklappt. Bitte versuche es gleich noch einmal.";
			}
			event.getHook().editOriginalEmbeds(MessageUtil.buildEmbed(title, desc, typ))
					.queue(sentMessage -> {
						scheduler.schedule(() -> {
							sentMessage.delete().queue(null, e -> {});
						}, 120, TimeUnit.SECONDS);
					});
		}, "VerifyCommand-" + event.getUser().getId()).start();

	}

}
