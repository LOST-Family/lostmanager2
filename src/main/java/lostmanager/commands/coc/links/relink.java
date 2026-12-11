package lostmanager.commands.coc.links;

import java.util.List;

import lostmanager.datawrapper.Player;
import lostmanager.datawrapper.User;
import lostmanager.dbutil.DBManager;
import lostmanager.dbutil.DBUtil;
import lostmanager.util.MessageUtil;
import net.dv8tion.jda.api.events.interaction.command.CommandAutoCompleteInteractionEvent;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.commands.Command;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;

public class relink extends ListenerAdapter {

	@SuppressWarnings("null")
	@Override
	public void onSlashCommandInteraction(SlashCommandInteractionEvent event) {
		if (!event.getName().equals("relink"))
			return;
		event.deferReply().queue();

		new Thread(() -> {
			String title = "User-Link";

			User userexecuted = new User(event.getUser().getId());
			if (!userexecuted.isColeaderOrHigher()) {
				event.getHook()
						.editOriginalEmbeds(MessageUtil.buildEmbed(title,
								"Du musst mindestens Vize-Anführer eines Clans sein, um diesen Befehl ausführen zu können.",
								MessageUtil.EmbedType.ERROR))
						.queue();
				return;
			}

			OptionMapping tagOption = event.getOption("tag");
			OptionMapping useroption = event.getOption("user");
			OptionMapping useridoption = event.getOption("userid");

			if (tagOption == null || (useroption == null && useridoption == null)) {
				event.getHook()
						.editOriginalEmbeds(MessageUtil.buildEmbed(title,
								"Der Tag und einer der anderen Parameter ist erforderlich!", MessageUtil.EmbedType.ERROR))
						.queue();
				return;
			}

			String tag = tagOption.getAsString().toUpperCase().replace("O", "0");
			if (!tag.startsWith("#")) {
				tag = "#" + tag;
			}
			String userid;
			if (useroption != null) {
				userid = useroption.getAsMentionable().getId();
			} else {
				userid = useridoption.getAsString().trim();
			}
			// Nur echte Nutzer (wie CR-/BS-Manager 2dca413): „user“ ist MENTIONABLE, eine Rolle
			// landete sonst als discord_id in players, Freitext („abc“, „<@…>“) ebenso.
			if ((useroption != null && useroption.getAsMentionable() instanceof net.dv8tion.jda.api.entities.Role)
					|| !link.istNutzerId(userid)) {
				event.getHook().editOriginalEmbeds(MessageUtil.buildEmbed(title,
						"Bitte einen Discord-Nutzer bzw. eine gültige Nutzer-ID (nur Ziffern) angeben, keine Rolle.",
						MessageUtil.EmbedType.ERROR)).queue();
				return;
			}

			Player p = new Player(tag);

			if (p.AccExists()) {
				if (p.IsLinked()) {
					DBUtil.executeUpdate("UPDATE players SET discord_id = ? WHERE coc_tag = ?", userid, tag);
					Player player = new Player(tag);
					String desc = "Der Spieler " + MessageUtil.unformat(player.getInfoStringAPI())
							+ " wurde erfolgreich mit dem User <@" + userid + "> verknüpft.";
					event.getHook().editOriginalEmbeds(MessageUtil.buildEmbed(title, desc, MessageUtil.EmbedType.SUCCESS))
							.queue();
					MessageUtil.sendUserPingHidden(event.getChannel(), userid);
				} else {
					String desc = "Der Spieler ist nicht verknüpft. Bitte verwende normal ``/link``.";
					event.getHook().editOriginalEmbeds(MessageUtil.buildEmbed(title, desc, MessageUtil.EmbedType.ERROR))
							.queue();
				}
			} else {
				String desc = "Der Spieler mit dem Tag " + tag + " existiert nicht oder es ist ein API-Fehler aufgetreten.";
				event.getHook().editOriginalEmbeds(MessageUtil.buildEmbed(title, desc, MessageUtil.EmbedType.ERROR))
						.queue();
			}
		}, "RelinkCommand-" + event.getUser().getId()).start();

	}
	
	@SuppressWarnings("null")
	@Override
	public void onCommandAutoCompleteInteraction(CommandAutoCompleteInteractionEvent event) {
		if (!event.getName().equals("relink"))
			return;

		new Thread(() -> {
			String focused = event.getFocusedOption().getName();
			String input = event.getFocusedOption().getValue();

			if (focused.equals("tag")) {
				List<Command.Choice> choices = DBManager.getPlayerlistAutocomplete(input, DBManager.InClanType.ALL);

				event.replyChoices(choices).queue(_ -> {
				}, _ -> {
				});
			}
		}, "RelinkAutocomplete-" + event.getUser().getId()).start();
	}

}
