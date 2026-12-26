package lostmanager.commands.coc.kickpoints;

import lostmanager.datawrapper.Kickpoint;
import lostmanager.datawrapper.User;
import lostmanager.dbutil.DBUtil;
import lostmanager.util.MessageUtil;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;

public class kpremove extends ListenerAdapter {

	@SuppressWarnings("null")
	@Override
	public void onSlashCommandInteraction(SlashCommandInteractionEvent event) {
		if (!event.getName().equals("kpremove"))
			return;
		event.deferReply().queue();

		new Thread(() -> {
		String title = "Kickpunkte";

		OptionMapping idOption = event.getOption("id");

		if (idOption == null) {
			event.getHook().editOriginalEmbeds(
					MessageUtil.buildEmbed(title, "Der Parameter id ist erforderlich!", MessageUtil.EmbedType.ERROR))
					.queue();
			return;
		}

		int id = event.getOption("id").getAsInt();

		Kickpoint kp = new Kickpoint(id);

		if (kp.getPlayer() == null) {
			event.getHook().editOriginalEmbeds(
					MessageUtil.buildEmbed(title, "Der Kickpunkt existiert nicht.", MessageUtil.EmbedType.ERROR))
					.queue();
			return;
		}

		User userexecuted = new User(event.getUser().getId());
		lostmanager.datawrapper.Clan kpClan = kp.getPlayer().getClanDB();

		// If the player is no longer in a clan, only a global admin can remove the kickpoint,
		// because there is no clan context to check coleader permissions against.
		if (kpClan == null) {
			if (!userexecuted.isAdmin()) {
				event.getHook().editOriginalEmbeds(MessageUtil.buildEmbed(title,
						"Der Spieler dieses Kickpunkts ist in keinem Clan. Nur ein Admin kann diesen Kickpunkt entfernen.",
						MessageUtil.EmbedType.ERROR)).queue();
				return;
			}
		} else if (!userexecuted.isColeaderOrHigherInClan(kpClan.getTag())) {
			event.getHook()
					.editOriginalEmbeds(MessageUtil.buildEmbed(title,
							"Du musst mindestens Vize-Anführer des Clans sein, um diesen Befehl ausführen zu können.",
							MessageUtil.EmbedType.ERROR))
					.queue();
			return;
		}

		String desc = "";

		if (kp.getDescription() != null) {
			// über die gemeinsame Stelle: setzt den DM-Merker zurück, wenn die Summe unter die Schwelle fällt
			var geloescht = lostmanager.util.KickpunktSchwelle.aendern(kp.getPlayer().getTag(),
					() -> DBUtil.executeUpdate("DELETE FROM kickpoints WHERE id = ?", id));
			if (geloescht == null || geloescht.getSecond() == null || geloescht.getSecond() < 1) {
				// DBUtil.executeUpdate schluckt SQL-Fehler und liefert null: nicht "gelöscht" melden
				event.getHook().editOriginalEmbeds(MessageUtil.buildEmbed(title,
						"Der Kickpunkt konnte nicht gelöscht werden (Datenbankfehler).", MessageUtil.EmbedType.ERROR))
						.queue();
				return;
			}
			desc += "Der Kickpunkt mit der ID " + id + " wurde gelöscht.";
			event.getHook().editOriginalEmbeds(MessageUtil.buildEmbed(title, desc, MessageUtil.EmbedType.SUCCESS))
					.queue();
		} else {
			desc += "Ein Kickpunkt mit dieser ID existiert nicht.";
			event.getHook().editOriginalEmbeds(MessageUtil.buildEmbed(title, desc, MessageUtil.EmbedType.ERROR))
					.queue();
		}

		}, "KpremoveCommand-" + event.getUser().getId()).start();

	}
}
