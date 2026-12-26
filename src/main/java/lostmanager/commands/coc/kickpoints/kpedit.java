package lostmanager.commands.coc.kickpoints;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

import lostmanager.datawrapper.Kickpoint;
import lostmanager.datawrapper.User;
import lostmanager.dbutil.DBUtil;
import lostmanager.util.KickpunktAblauf;
import lostmanager.util.MessageUtil;
import lostmanager.util.Tuple;
import net.dv8tion.jda.api.events.interaction.ModalInteractionEvent;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;
import net.dv8tion.jda.api.interactions.components.ActionRow;
import net.dv8tion.jda.api.interactions.modals.Modal;
import net.dv8tion.jda.api.interactions.components.text.TextInput;
import net.dv8tion.jda.api.interactions.components.text.TextInputStyle;

public class kpedit extends ListenerAdapter {

	@SuppressWarnings("null")
	@Override
	public void onSlashCommandInteraction(SlashCommandInteractionEvent event) {
		if (!event.getName().equals("kpedit"))
			return;
		String title = "Kickpunkte";

		OptionMapping idOption = event.getOption("id");

		if (idOption == null) {
			event.replyEmbeds(
					MessageUtil.buildEmbed(title, "Der Parameter id ist erforderlich!", MessageUtil.EmbedType.ERROR))
					.queue();
			return;
		}

		int id = event.getOption("id").getAsInt();

		Kickpoint kp = new Kickpoint(id);

		// Gibt es die ID nicht oder ist der Spieler in keinem Clan mehr, lief das früher
		// in eine NullPointerException (Discord zeigte nur "Anwendung reagiert nicht").
		if (kp.getPlayer() == null) {
			event.replyEmbeds(MessageUtil.buildEmbed(title, "Ein Kickpunkt mit dieser ID existiert nicht.",
					MessageUtil.EmbedType.ERROR)).queue();
			return;
		}

		User userexecuted = new User(event.getUser().getId());
		lostmanager.datawrapper.Clan kpClan = kp.getPlayer().getClanDB();
		// wie bei /kpremove: ohne Clan gibt es keinen Vize, gegen den man prüfen könnte
		if (kpClan == null) {
			if (!userexecuted.isAdmin()) {
				event.replyEmbeds(MessageUtil.buildEmbed(title,
						"Der Spieler dieses Kickpunkts ist in keinem Clan. Nur ein Admin kann diesen Kickpunkt bearbeiten.",
						MessageUtil.EmbedType.ERROR)).queue();
				return;
			}
		} else if (!userexecuted.isColeaderOrHigherInClan(kpClan.getTag())) {
			event.replyEmbeds(MessageUtil.buildEmbed(title,
					"Du musst mindestens Vize-Anführer des Clans sein, um diesen Befehl ausführen zu können.",
					MessageUtil.EmbedType.ERROR)).queue();
			return;
		}

		String desc = "";

		if (kp.getDescription() != null) {
			TextInput reasonti = TextInput.create("reason", "Grund", TextInputStyle.SHORT)
					.setPlaceholder("z.B. CW Angriff").setValue(kp.getDescription()).setMinLength(1)
					.setMaxLength(100).build();
			TextInput kpamountti = TextInput.create("amount", "Anzahl Kickpunkte", TextInputStyle.SHORT)
					.setPlaceholder("z.B. 1").setValue(kp.getAmount() + "").setMinLength(1).build();
			TextInput dateti = TextInput.create("date", "Datum", TextInputStyle.SHORT).setPlaceholder("z.B. 31.01.2025")
					.setValue(kp.getDate().atZoneSameInstant(ZoneId.of("Europe/Berlin")).format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))).setMinLength(1).build();

			Modal modal = Modal.create("kpedit_" + id, "Kickpunkt bearbeiten")
					.addComponents(ActionRow.of(reasonti), ActionRow.of(dateti), ActionRow.of(kpamountti)).build();

			event.replyModal(modal).queue();
		} else {
			desc += "Ein Kickpunkt mit dieser ID existiert nicht.";
			event.replyEmbeds(MessageUtil.buildEmbed(title, desc, MessageUtil.EmbedType.ERROR)).queue();
		}

	}

	@SuppressWarnings("null")
	@Override
	public void onModalInteraction(ModalInteractionEvent event) {
		if (event.getModalId().startsWith("kpedit")) {
			event.deferReply().queue();

			new Thread(() -> {
				int id = Integer.valueOf(event.getModalId().split("_")[1]);
				String title = "Kickpunkte";
				String reason = event.getValue("reason").getAsString();
				String amountstr = event.getValue("amount").getAsString();
				int amount = -1;
				try {
					amount = Integer.valueOf(amountstr);
				} catch (Exception ex) {
					event.getHook().editOriginalEmbeds(
							MessageUtil.buildEmbed(title, "Die Anzahl muss eine Zahl sein.", MessageUtil.EmbedType.ERROR))
							.queue();
					return;
				}
				String date = event.getValue("date").getAsString();

				DateTimeFormatter formatter = DateTimeFormatter.ofPattern("dd.MM.yyyy");
				boolean validdate;
				try {
					LocalDate.parse(date, formatter);
					validdate = true;
				} catch (DateTimeParseException e) {
					validdate = false;
				}
				if (!validdate) {
					event.getHook().editOriginalEmbeds(MessageUtil.buildEmbed(title,
							"Ungültiges Format für die Datums-Eingabe. Nutze dd.MM.yyyy", MessageUtil.EmbedType.ERROR))
							.queue();
					return;
				}

				LocalDate localdate = LocalDate.parse(date, formatter);
				LocalDateTime dateTime = localdate.atStartOfDay();
				ZoneId zone = ZoneId.of("Europe/Berlin");
				ZonedDateTime zonedDateTime = dateTime.atZone(zone);
				Timestamp timestampcreated = Timestamp.from(zonedDateTime.toInstant());
				Timestamp timestampnow = Timestamp.from(Instant.now());

				// Der Ablauf wandert mit dem Datum mit (siehe KickpunktAblauf)
				Kickpoint kp = new Kickpoint(id);
				OffsetDateTime alterAblauf = kp.getExpirationDate();
				OffsetDateTime neuerAblauf = KickpunktAblauf.mitDatumVerschoben(kp.getDate(), alterAblauf, localdate);

				final int menge = amount;
				final String grund = reason;
				lostmanager.datawrapper.Player kpSpieler = kp.getPlayer();
				// über die gemeinsame Stelle: prüft danach die DM-Schwelle des Clans (KickpunktSchwelle)
				Tuple<Long, Integer> result = lostmanager.util.KickpunktSchwelle.aendern(
						kpSpieler == null ? null : kpSpieler.getTag(), () -> neuerAblauf != null
								? DBUtil.executeUpdate(
										"UPDATE kickpoints SET description = ?, amount = ?, date = ?, expires_at = ?, updated_at = ? WHERE id = ?",
										grund, menge, timestampcreated, Timestamp.from(neuerAblauf.toInstant()), timestampnow, id)
								: DBUtil.executeUpdate(
										"UPDATE kickpoints SET description = ?, amount = ?, date = ?, updated_at = ? WHERE id = ?",
										grund, menge, timestampcreated, timestampnow, id));

				if (result == null || result.getSecond() == null || result.getSecond() < 1) {
					event.getHook().editOriginalEmbeds(MessageUtil.buildEmbed(title,
							"Der Kickpunkt konnte nicht gespeichert werden (gibt es ihn noch? Grund höchstens 100 Zeichen).",
							MessageUtil.EmbedType.ERROR)).queue();
					return;
				}

				String desc = "### Der Kickpunkt wurde bearbeitet.\n";
				desc += "ID: " + id + "\n";
				desc += "Grund: " + reason + "\n";
				desc += "Datum: " + date + "\n";
				desc += "Anzahl: " + amount + "\n";
				if (neuerAblauf != null) {
					desc += "Läuft ab: " + neuerAblauf.atZoneSameInstant(zone).format(formatter)
							+ (neuerAblauf.equals(alterAblauf) ? "" : " (mit dem Datum verschoben)") + "\n";
					if (neuerAblauf.toInstant().isBefore(Instant.now())) {
						desc += "### Achtung: Der Kickpunkt ist bereits abgelaufen.\n";
					}
				}

				event.getHook().editOriginalEmbeds(MessageUtil.buildEmbed(title, desc, MessageUtil.EmbedType.SUCCESS))
						.queue();
			}, "KpeditModal-" + event.getUser().getId()).start();
		}
	}

}
