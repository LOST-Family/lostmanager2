package lostmanager.commands.discord.util;

import java.awt.Color;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import lostmanager.Bot;
import lostmanager.datawrapper.Giveaway;
import lostmanager.datawrapper.GiveawayEntry;
import lostmanager.datawrapper.GiveawayRegel;
import lostmanager.datawrapper.GiveawayRegel.Regeln;
import lostmanager.datawrapper.User;
import lostmanager.commands.discord.util.GiveawayTeilnahme.Ergebnis;
import lostmanager.commands.discord.util.GiveawayTeilnahme.Rollenstand;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Message.MentionType;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.channel.middleman.GuildChannel;
import net.dv8tion.jda.api.entities.channel.middleman.MessageChannel;
import net.dv8tion.jda.api.entities.emoji.Emoji;
import net.dv8tion.jda.api.events.interaction.command.CommandAutoCompleteInteractionEvent;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.EntitySelectInteractionEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.InteractionHook;
import net.dv8tion.jda.api.interactions.commands.Command;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;
import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.OptionData;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;
import net.dv8tion.jda.api.interactions.commands.build.SubcommandData;
import net.dv8tion.jda.api.utils.MarkdownSanitizer;
import net.dv8tion.jda.api.interactions.components.LayoutComponent;
import net.dv8tion.jda.api.interactions.components.buttons.Button;

@SuppressWarnings("null")
public class giveaway extends ListenerAdapter {

    private static final String GIVEAWAY_ROLE_ID = resolveGiveawayRoleId();

    private static String resolveGiveawayRoleId() {
        String fromEnv = System.getenv("GIVEAWAY_ROLE_ID");
        return (fromEnv != null && !fromEnv.isEmpty()) ? fromEnv : "1489926297000870009";
    }
    private static final Pattern DURATION_PATTERN = Pattern.compile("^(\\d+)([mhd])$");

    // ─── Permission Check ────────────────────────────────────────────

    private boolean hasGiveawayPermission(SlashCommandInteractionEvent event) {
        return hatGiveawayRecht(event.getUser().getId(), event.getMember());
    }

    /** Admin laut DB oder Giveaway-Rolle. */
    static boolean hatGiveawayRecht(String userId, Member member) {
        User user = new User(userId).refreshData();
        if (user.isAdmin()) return true;
        return member != null && member.getRoles().stream()
                .anyMatch(r -> r.getId().equals(GIVEAWAY_ROLE_ID));
    }

    /**
     * Wer darf ein laufendes Giveaway veraendern? Der Host seines eigenen Giveaways
     * plus die, die ohnehin Giveaways anlegen duerfen (Admin oder Giveaway-Rolle).
     * Ausdruecklich nicht: Teilnehmer — sonst koennte sich jeder selbst die Chancen
     * hochsetzen.
     */
    private boolean darfGiveawayAendern(SlashCommandInteractionEvent event, Giveaway giveaway) {
        return darfGiveawayAendern(event.getUser().getId(), event.getMember(), giveaway);
    }

    /** Dieselbe Regel für Autocomplete und Teilnehmerliste (dort gibt es kein Slash-Ereignis). */
    static boolean darfGiveawayAendern(String userId, Member member, Giveaway giveaway) {
        if (userId.equals(giveaway.getHostDiscordId())) return true;
        return hatGiveawayRecht(userId, member);
    }

    /** Neue Antworten pingen nie (Sperren/Erlaubt-Listen nennen Rollen und Nutzer). */
    static final EnumSet<MentionType> KEINE_PINGS = EnumSet.noneOf(MentionType.class);

    // ─── Auto Complete Handler ───────────────────────────────────────

    @Override
    public void onCommandAutoCompleteInteraction(CommandAutoCompleteInteractionEvent event) {
        if (!event.getName().equals("giveaway")) return;
        String subName = event.getSubcommandName();
        if ("unblock".equals(subName)) {
            sperrenVorschlagen(event);
            return;
        }
        if (!"reroll".equals(subName) && !"removeparticipant".equals(subName)) return;

        OptionMapping idMapping = event.getOption("giveaway_id");
        if (idMapping == null) {
            event.replyChoices(Collections.emptyList()).queue();
            return;
        }

        long giveawayId;
        try {
            giveawayId = idMapping.getAsLong();
        } catch (NumberFormatException e) {
            event.replyChoices(Collections.emptyList()).queue();
            return;
        }

        Giveaway giveaway = Giveaway.getById(giveawayId);
        if (giveaway == null) {
            event.replyChoices(Collections.emptyList()).queue();
            return;
        }

        List<String> userIds;
        if ("reroll".equals(subName)) {
            if (giveaway.getWinners() == null || giveaway.getWinners().isEmpty()) {
                event.replyChoices(Collections.emptyList()).queue();
                return;
            }
            userIds = java.util.Arrays.asList(giveaway.getWinners().split(","));
        } else {
            // removeparticipant
            userIds = GiveawayEntry.getEntries(giveawayId);
            if (userIds == null || userIds.isEmpty()) {
                event.replyChoices(Collections.emptyList()).queue();
                return;
            }
        }

        String input = event.getFocusedOption().getValue().toLowerCase();
        List<Command.Choice> choices = new ArrayList<>();

        for (String wId : userIds) {
            String idStr = wId.trim();
            if (idStr.isEmpty()) continue;
            
            // wir versuchen namen vom nutzer aufzulösen
            net.dv8tion.jda.api.entities.Member member = event.getGuild() != null ? event.getGuild().getMemberById(idStr) : null;
            net.dv8tion.jda.api.entities.User dUser = event.getJDA().getUserById(idStr);
            String name = idStr;
            if (member != null) {
                name = member.getEffectiveName();
            } else if (dUser != null) {
                name = dUser.getName();
            }

            if (name.toLowerCase().contains(input) || idStr.contains(input)) {
                choices.add(new Command.Choice(name, idStr));
            }
            if (choices.size() >= 25) break; 
        }

        event.replyChoices(choices).queue();
    }

    /**
     * Vorschläge für {@code /giveaway unblock}: die bestehenden Sperren. Nur wer das Giveaway
     * ändern darf, sieht sie – Sperren sind nie öffentlich, und das Autocomplete sieht jeder,
     * der den Befehl tippt.
     */
    private void sperrenVorschlagen(CommandAutoCompleteInteractionEvent event) {
        try {
            OptionMapping idMapping = event.getOption("giveaway_id");
            Giveaway giveaway = null;
            if (idMapping != null) {
                try {
                    giveaway = Giveaway.getById(idMapping.getAsLong());
                } catch (NumberFormatException | IllegalStateException e) {
                    giveaway = null;
                }
            }
            if (giveaway == null || !darfGiveawayAendern(event.getUser().getId(), event.getMember(), giveaway)) {
                event.replyChoices(Collections.emptyList()).queue();
                return;
            }
            Regeln regeln = GiveawayRegel.laden(giveaway.getId());
            if (regeln == null) {
                event.replyChoices(Collections.emptyList()).queue();
                return;
            }
            event.replyChoices(sperrVorschlaege(regeln, event.getFocusedOption().getValue(),
                    guildVon(giveaway, event.getJDA()), event.getJDA())).queue();
        } catch (RuntimeException e) {
            System.err.println("Giveaway-Autocomplete (unblock) fehlgeschlagen: " + e.getMessage());
            event.replyChoices(Collections.emptyList()).queue();
        }
    }

    /** Höchstens 25 Vorschläge, Anzeigename höchstens 100 Zeichen (Discord-Grenzen). */
    static List<Command.Choice> sperrVorschlaege(Regeln regeln, String eingabe, Guild guild, JDA jda) {
        String such = eingabe == null ? "" : eingabe.toLowerCase();
        List<Command.Choice> choices = new ArrayList<>();
        for (String id : regeln.gesperrteNutzer()) {
            String name = "Nutzer: " + anzeigename(guild, jda, id);
            if (name.toLowerCase().contains(such) || id.contains(such)) {
                choices.add(new Command.Choice(kuerzen(name, 100), "nutzer:" + id));
            }
            if (choices.size() >= 25) return choices;
        }
        for (String id : regeln.gesperrteRollen()) {
            String name = "Rolle: " + rollenname(guild, id);
            if (name.toLowerCase().contains(such) || id.contains(such)) {
                choices.add(new Command.Choice(kuerzen(name, 100), "rolle:" + id));
            }
            if (choices.size() >= 25) return choices;
        }
        return choices;
    }

    /** Kürzt auf {@code max} Zeichen; wenn möglich an einer Wortgrenze, damit keine Erwähnung zerbricht. */
    static String kuerzen(String s, int max) {
        if (s.length() <= max) return s;
        int schnitt = max - 1;
        int grenze = Math.max(s.lastIndexOf(' ', schnitt), s.lastIndexOf('\n', schnitt));
        if (grenze > max - 60) schnitt = grenze;
        return s.substring(0, schnitt) + "…";
    }

    // ─── Duration Parsing ────────────────────────────────────────────

    static final long MAX_DAUER_MS = 366L * 24 * 60 * 60 * 1000;

    /**
     * Parse a duration string like "5d", "2h", "30m" into milliseconds.
     * @return milliseconds, or -1 if invalid
     */
    static long parseDuration(String input) {
        Matcher m = DURATION_PATTERN.matcher(input.trim().toLowerCase());
        if (!m.matches()) return -1;
        // Höchstens ein Jahr. Vorher warf „99999999999999999999m“ (NumberFormatException)
        // bzw. „9999999999d“ (Überlauf/DateTimeException) ohne Antwort (Review 09.12.2026).
        if (m.group(1).length() > 6) return -1;
        long value = Long.parseLong(m.group(1));
        long ms = switch (m.group(2)) {
            case "m" -> value * 60 * 1000L;
            case "h" -> value * 60 * 60 * 1000L;
            case "d" -> value * 24 * 60 * 60 * 1000L;
            default -> -1;
        };
        return ms > MAX_DAUER_MS ? -1 : ms;
    }

    // ─── Slash Command Router ────────────────────────────────────────

    @Override
    public void onSlashCommandInteraction(@javax.annotation.Nonnull SlashCommandInteractionEvent event) {
        if (!event.getName().equals("giveaway")) return;

        String subcmd = event.getSubcommandName();
        if (subcmd == null) {
            event.reply("Unbekannter Subcommand.").setEphemeral(true).queue();
            return;
        }

        switch (subcmd) {
            case "create" -> handleCreate(event);
            case "end" -> handleEnd(event);
            case "setwinners" -> handleSetWinners(event);
            case "setduration" -> handleSetDuration(event);
            case "participants" -> handleParticipants(event);
            case "list" -> handleList(event);
            case "reroll" -> handleReroll(event);
            case "addparticipant" -> handleAddParticipant(event);
            case "removeparticipant" -> handleRemoveParticipant(event);
            case "setprize" -> handleSetPrize(event);
            case "block" -> handleBlock(event);
            case "unblock" -> handleUnblock(event);
            case "restrict" -> handleRestrict(event);
            case "unrestrict" -> handleUnrestrict(event);
            default -> event.reply("Unbekannter Subcommand.").setEphemeral(true).queue();
        }
    }

    // ─── Subcommand Handlers ─────────────────────────────────────────

    private void handleCreate(SlashCommandInteractionEvent event) {
        if (!hasGiveawayPermission(event)) {
            event.reply("❌ Keine Berechtigung! Nur Admins und berechtigte Rollen können Giveaways erstellen.")
                    .setEphemeral(true).queue();
            return;
        }

        String durationStr = event.getOption("duration").getAsString();
        int winners = event.getOption("winners").getAsInt();
        String prize = event.getOption("prize").getAsString();

        if (winners < 1) {
            event.reply("❌ Es muss mindestens 1 Gewinner geben.").setEphemeral(true).queue();
            return;
        }

        if (prize.length() > 200) {
            // Alte Befehlsregistrierung ohne Höchstlänge: vor dem Anlegen abweisen, nicht danach scheitern.
            event.reply("❌ Der Preis darf höchstens 200 Zeichen lang sein.").setEphemeral(true).queue();
            return;
        }

        long durationMs = parseDuration(durationStr);
        if (durationMs <= 0) {
            event.reply("❌ Ungültiges Zeitformat! Nutze z.B. `30m`, `2h` oder `5d` (höchstens ein Jahr).").setEphemeral(true).queue();
            return;
        }

        // Optional: nur Mitglieder einer Rolle dürfen teilnehmen (wie /giveaway restrict).
        OptionMapping rolleOpt = event.getOption("rolle");
        Role nurFuer = rolleOpt != null ? rolleOpt.getAsRole() : null;
        if (nurFuer != null) {
            String problem = rollenProblem(nurFuer, event.getGuild(), true);
            if (problem != null) {
                event.reply(problem).setEphemeral(true).setAllowedMentions(KEINE_PINGS).queue();
                return;
            }
        }

        Timestamp endTime = Timestamp.from(Instant.now().plusMillis(durationMs));
        long endEpochSeconds = endTime.toInstant().getEpochSecond();

        Giveaway giveaway = Giveaway.create(prize, winners, event.getUser().getId(),
                event.getChannel().getId(), endTime);

        if (giveaway == null) {
            System.err.println("Giveaway creation failed: Giveaway.create returned null");
            event.reply("❌ Fehler beim Erstellen des Giveaways.").setEphemeral(true).queue();
            return;
        }

        if (nurFuer != null && GiveawayRegel.hinzufuegen(giveaway.getId(), GiveawayRegel.Art.ERLAUBT_ROLLE,
                nurFuer.getId(), event.getUser().getId()) < 0) {
            // Ohne die Beschränkung darf es nicht starten – sonst könnte jeder mitmachen. Es wurde
            // noch nichts gepostet: die Zeile wieder weg (bleibt sie stehen, geht sie beendet zu).
            if (!giveaway.loeschen()) giveaway.end(null);
            System.err.println("Giveaway " + giveaway.getId() + ": Rollenbeschränkung nicht speicherbar, nicht gestartet.");
            event.reply("❌ Die Rollenbeschränkung ließ sich nicht speichern – das Giveaway wurde nicht gestartet. Bitte erneut versuchen.")
                    .setEphemeral(true).queue();
            return;
        }

        EmbedBuilder eb = buildGiveawayEmbed(giveaway, endEpochSeconds, false, null);

        event.replyEmbeds(eb.build())
                .addActionRow(
                        Button.success("giveaway_join_" + giveaway.getId(), "Teilnehmen")
                                .withEmoji(Emoji.fromUnicode("🎉"))
                )
                .queue(hook -> {
                    hook.retrieveOriginal().queue(msg -> {
                        giveaway.setMessageId(msg.getId());
                        scheduleGiveaway(giveaway, event.getJDA());
                    });
                });
    }

    private void handleEnd(SlashCommandInteractionEvent event) {
        if (!hasGiveawayPermission(event)) {
            event.reply("❌ Keine Berechtigung!").setEphemeral(true).queue();
            return;
        }

        long giveawayId = event.getOption("giveaway_id").getAsLong();
        Giveaway giveaway = Giveaway.getById(giveawayId);

        if (giveaway == null) {
            event.reply("❌ Giveaway mit ID `" + giveawayId + "` nicht gefunden.").setEphemeral(true).queue();
            return;
        }

        if (giveaway.isEnded()) {
            event.reply("❌ Dieses Giveaway ist bereits beendet.").setEphemeral(true).queue();
            return;
        }

        event.reply("Möchtest du die Gewinner jetzt auslosen?")
                .setEphemeral(true)
                .addActionRow(
                        Button.success("giveaway_endroll_" + giveawayId, "Jetzt auslosen"),
                        Button.danger("giveaway_endclose_" + giveawayId, "Ohne Gewinner schließen")
                )
                .queue();
    }

    private void handleSetWinners(SlashCommandInteractionEvent event) {
        long giveawayId = event.getOption("giveaway_id").getAsLong();
        Giveaway giveaway = Giveaway.getById(giveawayId);

        if (giveaway == null) {
            event.reply("❌ Giveaway mit ID `" + giveawayId + "` nicht gefunden.").setEphemeral(true).queue();
            return;
        }

        if (!darfGiveawayAendern(event, giveaway)) {
            event.reply("❌ Keine Berechtigung! Das kann nur der Host dieses Giveaways oder ein Admin.")
                    .setEphemeral(true).queue();
            return;
        }

        if (giveaway.isEnded()) {
            event.reply("❌ Dieses Giveaway ist bereits beendet. Die Gewinner stehen fest — "
                    + "nutze `/giveaway reroll`, wenn du neu auslosen willst.").setEphemeral(true).queue();
            return;
        }

        int neu = event.getOption("winners").getAsInt();
        if (neu < 1) {
            event.reply("❌ Es muss mindestens 1 Gewinner geben.").setEphemeral(true).queue();
            return;
        }

        int alt = giveaway.getWinnerCount();
        if (neu == alt) {
            event.reply("Die Gewinneranzahl steht bereits auf **" + alt + "**.").setEphemeral(true).queue();
            return;
        }

        if (!giveaway.setWinnerCount(neu)) {
            event.reply("❌ Fehler beim Speichern der neuen Gewinneranzahl.").setEphemeral(true).queue();
            return;
        }

        // Die Nachricht im Kanal traegt die Anzahl im Feld "Gewinner" — sonst stuende dort
        // bis zum Auslosen weiter der alte Wert.
        editGiveawayMessage(giveaway, event.getJDA(), null);

        String antwort = "✅ Gewinneranzahl von **" + alt + "** auf **" + neu + "** geaendert.";
        int teilnehmer = giveaway.getEntryCount();
        if (neu > teilnehmer) {
            antwort += "\n⚠️ Es nehmen derzeit nur " + teilnehmer + " teil — ausgelost wird dann entsprechend weniger.";
        }
        event.reply(antwort).setEphemeral(true).queue();
    }

    private void handleSetDuration(SlashCommandInteractionEvent event) {
        long giveawayId = event.getOption("giveaway_id").getAsLong();
        Giveaway giveaway = Giveaway.getById(giveawayId);

        if (giveaway == null) {
            event.reply("❌ Giveaway mit ID `" + giveawayId + "` nicht gefunden.").setEphemeral(true).queue();
            return;
        }

        if (!darfGiveawayAendern(event, giveaway)) {
            event.reply("❌ Keine Berechtigung! Das kann nur der Host dieses Giveaways oder ein Admin.")
                    .setEphemeral(true).queue();
            return;
        }

        if (giveaway.isEnded()) {
            event.reply("❌ Dieses Giveaway ist bereits beendet. Die Gewinner stehen fest — "
                    + "nutze `/giveaway reroll`, wenn du neu auslosen willst.").setEphemeral(true).queue();
            return;
        }

        long durationMs = parseDuration(event.getOption("duration").getAsString());
        if (durationMs <= 0) {
            event.reply("❌ Ungültiges Zeitformat! Nutze z.B. `30m`, `2h` oder `5d` (höchstens ein Jahr).")
                    .setEphemeral(true).queue();
            return;
        }

        Timestamp neueEndzeit = Timestamp.from(Instant.now().plusMillis(durationMs));
        if (!neueEndzeit.after(new Timestamp(System.currentTimeMillis()))) {
            event.reply("❌ Das neue Ende muss in der Zukunft liegen.").setEphemeral(true).queue();
            return;
        }

        long alt = giveaway.getEndTime().toInstant().getEpochSecond();
        if (!giveaway.setEndTime(neueEndzeit)) {
            event.reply("❌ Fehler beim Speichern der neuen Endzeit (evtl. ist das Giveaway gerade beendet worden).")
                    .setEphemeral(true).queue();
            return;
        }

        // Der alte Timer bleibt bestehen, tut aber nichts: er liest die Endzeit vor dem
        // Auslosen frisch aus der Datenbank (siehe endzeitErreicht). Darum nur neu planen.
        scheduleGiveaway(giveaway, event.getJDA());
        // Embed mit dem neuen Countdown.
        editGiveawayMessage(giveaway, event.getJDA(), null);

        long neu = neueEndzeit.toInstant().getEpochSecond();
        event.reply("✅ Ende von <t:" + alt + ":f> auf <t:" + neu + ":f> (<t:" + neu + ":R>) geändert.")
                .setEphemeral(true).queue();
    }

    private void handleReroll(SlashCommandInteractionEvent event) {
        if (!hasGiveawayPermission(event)) {
            event.reply("❌ Keine Berechtigung!").setEphemeral(true).queue();
            return;
        }

        long giveawayId = event.getOption("giveaway_id").getAsLong();
        Giveaway giveaway = Giveaway.getById(giveawayId);

        if (giveaway == null) {
            event.reply("❌ Giveaway mit ID `" + giveawayId + "` nicht gefunden.").setEphemeral(true).queue();
            return;
        }

        List<String> entries = new ArrayList<>(giveaway.getEntryDiscordIds());

        if (entries.isEmpty()) {
            event.reply("❌ Es gibt keine Teilnehmer zum Auslosen.").setEphemeral(true).queue();
            return;
        }

        // Ab hier ggf. Rollen-Abfragen bei Discord (Teilnahmeregeln): erst aufschieben und
        // außerhalb des JDA-Ereignis-Threads weiter.
        event.deferReply(true).queue();
        final Giveaway gw = giveaway;
        langsam.execute(() -> {
            try {
                rerollAusfuehren(event, gw, entries);
            } catch (RuntimeException e) {
                System.err.println("Giveaway " + gw.getId() + ": reroll fehlgeschlagen: " + e.getMessage());
                antworten(event, "❌ Beim Neu-Auslosen ist ein Fehler aufgetreten.");
            }
        });
    }

    /** Wo Langsames läuft (Rollen-Abfragen bei Discord); Tests setzen es auf „sofort“. */
    static java.util.concurrent.Executor langsam = r -> Bot.schedulertasks.execute(r);

    private void rerollAusfuehren(SlashCommandInteractionEvent event, Giveaway giveaway, List<String> entries) {
        Auswahl auswahl = berechtigteFuerZiehung(giveaway, entries, event.getJDA());
        if (auswahl.fehler() != null) {
            antworten(event, "❌ Nicht neu ausgelost: " + auswahl.fehler() + " Bitte gleich noch einmal versuchen.");
            return;
        }

        OptionMapping whoOption = event.getOption("who");
        String whoId = whoOption != null ? whoOption.getAsString() : null;

        if (whoId != null) {
            if (giveaway.getWinners() == null || !java.util.Arrays.asList(giveaway.getWinners().split(",")).contains(whoId)) {
                antworten(event, "❌ Dieser User ist derzeit kein Gewinner.");
                return;
            }

            List<String> currentWinners = new ArrayList<>(java.util.Arrays.asList(giveaway.getWinners().split(",")));
            currentWinners.remove(whoId);

            List<String> candidates = new ArrayList<>(auswahl.berechtigte());
            candidates.removeAll(currentWinners);
            candidates.remove(whoId);

            if (candidates.isEmpty()) {
                antworten(event, "❌ Es gibt keine weiteren teilnahmeberechtigten Teilnehmer, die nicht schon gewonnen haben."
                        + ausgeschlossenHinweis(auswahl));
                return;
            }

            Collections.shuffle(candidates);
            String newWinnerId = candidates.get(0);
            currentWinners.add(newWinnerId);

            String winnersCSV = String.join(",", currentWinners);
            giveaway.end(winnersCSV);

            editGiveawayMessage(giveaway, event.getJDA(), currentWinners);
            pingWinners(giveaway, event.getJDA(), Collections.singletonList(newWinnerId));

            antworten(event, "✅ <@" + whoId + "> wurde durch <@" + newWinnerId + "> ersetzt." + ausgeschlossenHinweis(auswahl));
            return;
        }

        List<String> pool = new ArrayList<>(auswahl.berechtigte());
        if (pool.isEmpty()) {
            antworten(event, "❌ Keiner der " + entries.size() + " Teilnehmer erfüllt die Teilnahmeregeln – nichts ausgelost."
                    + ausgeschlossenHinweis(auswahl));
            return;
        }

        Collections.shuffle(pool);
        int winnersToPick = Math.min(giveaway.getWinnerCount(), pool.size());
        List<String> winnerIds = pool.subList(0, winnersToPick);
        String winnersCSV = String.join(",", winnerIds);

        giveaway.end(winnersCSV);
        editGiveawayMessage(giveaway, event.getJDA(), winnerIds);
        pingWinners(giveaway, event.getJDA(), winnerIds);

        antworten(event, "✅ Giveaway erfolgreich neu ausgelost." + ausgeschlossenHinweis(auswahl));
    }

    /** Nur für den Aufrufer: wie viele die Regeln aus der Ziehung genommen haben. */
    private static String ausgeschlossenHinweis(Auswahl a) {
        int raus = a.ausgeschlossen().size();
        if (raus == 0) return "";
        return "\nℹ️ " + raus + (raus == 1 ? " Teilnehmer erfüllt" : " Teilnehmer erfüllen")
                + " die Teilnahmeregeln nicht (Sperre, fehlende Rolle oder nicht mehr auf dem Server) und "
                + (raus == 1 ? "war" : "waren") + " nicht im Topf.";
    }

    private void handleAddParticipant(SlashCommandInteractionEvent event) {
        if (!hasGiveawayPermission(event)) {
            event.reply("❌ Keine Berechtigung!").setEphemeral(true).queue();
            return;
        }

        long giveawayId = event.getOption("giveaway_id").getAsLong();
        Giveaway giveaway = Giveaway.getById(giveawayId);

        if (giveaway == null) {
            event.reply("❌ Giveaway mit ID `" + giveawayId + "` nicht gefunden.").setEphemeral(true).queue();
            return;
        }

        if (giveaway.isEnded()) {
            event.reply("❌ Dieses Giveaway ist bereits beendet.").setEphemeral(true).queue();
            return;
        }

        OptionMapping whoOpt = event.getOption("who");
        net.dv8tion.jda.api.entities.User whoUser = whoOpt.getAsUser();
        String discordId = whoUser.getId();
        // Das Mitglied samt Rollen liefert Discord mit dem Befehl mit; fehlt es, ist er nicht auf dem Server.
        Member whoMember = whoOpt.getAsMember();
        Guild guild = event.getGuild();
        String name = whoMember != null ? whoMember.getEffectiveName() : whoUser.getName();
        String nameMd = "`" + name.replace("`", "'") + "`";

        Beitritt b = beitreten(giveawayId, discordId,
                id -> whoMember != null ? Rollenstand.mitglied(whoMember) : ausZwischenspeicher(guild, id));
        switch (b.stand()) {
            case ABGELEHNT -> event.reply(ablehnungFuerHost(b, nameMd)).setEphemeral(true)
                    .setAllowedMentions(KEINE_PINGS).queue();
            case SCHON_DABEI -> event.reply("❌ Dieser User nimmt bereits teil.").setEphemeral(true).queue();
            case FEHLER -> event.reply("❌ Fehler beim Hinzufügen.").setEphemeral(true).queue();
            case AUFGENOMMEN -> {
                event.reply("✅ Teilnehmer " + nameMd + " erfolgreich hinzugefügt.").setEphemeral(true)
                        .setAllowedMentions(KEINE_PINGS).queue();
                editGiveawayMessage(giveaway, event.getJDA(), null);
            }
        }
    }

    private void handleRemoveParticipant(SlashCommandInteractionEvent event) {
        if (!hasGiveawayPermission(event)) {
            event.reply("❌ Keine Berechtigung!").setEphemeral(true).queue();
            return;
        }

        long giveawayId = event.getOption("giveaway_id").getAsLong();
        Giveaway giveaway = Giveaway.getById(giveawayId);

        if (giveaway == null) {
            event.reply("❌ Giveaway mit ID `" + giveawayId + "` nicht gefunden.").setEphemeral(true).queue();
            return;
        }

        if (giveaway.isEnded()) {
            event.reply("❌ Dieses Giveaway ist bereits beendet.").setEphemeral(true).queue();
            return;
        }

        String whoId = event.getOption("who").getAsString();
        
        if (!GiveawayEntry.hasEntry(giveawayId, whoId)) {
            // Durch eine Regel entfernt? Dann heißt der Befehl: soll auch nicht zurückkommen.
            event.reply(GiveawayEntry.vergessen(giveawayId, whoId)
                    ? "✅ Dieser User nimmt gerade nicht teil (durch eine Teilnahmeregel entfernt) und wird auch nicht mehr automatisch zurückgeholt."
                    : "❌ Dieser User nimmt nicht teil.").setEphemeral(true).queue();
            return;
        }

        boolean removed = GiveawayEntry.removeEntry(giveawayId, whoId);
        // Auch vergessen, falls eine Regel ihn früher (oder gerade eben) entfernt hatte: Von Hand
        // Entfernte kommen bei unblock/unrestrict nicht zurück.
        GiveawayEntry.vergessen(giveawayId, whoId);
        if (removed) {
            String name = whoId;
            net.dv8tion.jda.api.entities.Member member = event.getGuild() != null ? event.getGuild().getMemberById(whoId) : null;
            net.dv8tion.jda.api.entities.User dUser = event.getJDA().getUserById(whoId);
            if (member != null) {
                name = member.getEffectiveName();
            } else if (dUser != null) {
                name = dUser.getName();
            }
            event.reply("✅ Teilnehmer `" + name + "` erfolgreich entfernt.").setEphemeral(true)
                    .setAllowedMentions(KEINE_PINGS).queue();
            editGiveawayMessage(giveaway, event.getJDA(), null);
        } else {
            event.reply("❌ Fehler beim Entfernen.").setEphemeral(true).queue();
        }
    }

    private void handleParticipants(SlashCommandInteractionEvent event) {
        long giveawayId = event.getOption("giveaway_id").getAsLong();
        Giveaway giveaway = Giveaway.getById(giveawayId);

        if (giveaway == null) {
            event.reply("❌ Giveaway mit ID `" + giveawayId + "` nicht gefunden.").setEphemeral(true).queue();
            return;
        }

        List<String> entries = giveaway.getEntryDiscordIds();

        EmbedBuilder eb = new EmbedBuilder();
        eb.setTitle("Teilnehmer — " + giveaway.getPrize() + " (ID: " + giveaway.getId() + ")");
        eb.setColor(giveaway.isEnded() ? Color.RED : new Color(0x2ecc71));

        // Teilnahmeregeln nur für die, die das Giveaway ändern dürfen – Sperren sind nie öffentlich.
        String regelText = null;
        if (darfGiveawayAendern(event, giveaway)) {
            Regeln regeln = GiveawayRegel.laden(giveawayId);
            regelText = regeln == null ? "⚠️ Teilnahmeregeln gerade nicht ladbar."
                    : regelUebersicht(regeln, guildVon(giveaway, event.getJDA()), event.getJDA());
        }

        if (entries.isEmpty()) {
            eb.setDescription(regelText != null ? regelText + "\n\nKeine Teilnehmer." : "Keine Teilnehmer.");
        } else {
            if (regelText != null) eb.setDescription(regelText);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < entries.size(); i++) {
                String mention = "<@" + entries.get(i) + ">";
                // Discord embed field limit is 1024 chars
                if (sb.length() + mention.length() + 2 > 1000) {
                    eb.addField("Teilnehmer", sb.toString(), false);
                    sb = new StringBuilder();
                }
                sb.append(mention);
                if (i < entries.size() - 1) sb.append(", ");
            }
            if (sb.length() > 0) {
                eb.addField("Teilnehmer (" + entries.size() + ")", sb.toString(), false);
            }
            // Ab gut 240 Teilnehmern wären es über 6000 Zeichen – JDA würfe beim Bau.
            List<String[]> felder = new java.util.ArrayList<>();
            for (var f : eb.getFields()) {
                felder.add(new String[]{f.getName(), f.getValue()});
            }
            int passt = lostmanager.util.LangeListe.passendeFelder(felder, eb.getDescriptionBuilder().length()
                    + ("Teilnehmer — " + giveaway.getPrize() + " (ID: " + giveaway.getId() + ")").length());
            if (passt < felder.size()) {
                eb.clearFields();
                for (int i = 0; i < passt; i++) {
                    eb.addField(felder.get(i)[0], felder.get(i)[1], false);
                }
                eb.setFooter("… und weitere – insgesamt " + entries.size() + " Teilnehmer");
            }
        }

        event.replyEmbeds(eb.build()).setEphemeral(true).queue();
    }

    private void handleList(SlashCommandInteractionEvent event) {
        var typeOption = event.getOption("type");
        Boolean activeOnly = null;
        if (typeOption != null) {
            String typeStr = typeOption.getAsString();
            if (typeStr.equals("Active")) activeOnly = true;
            else if (typeStr.equals("Inactive")) activeOnly = false;
        }

        List<Giveaway> giveaways = Giveaway.getAll(activeOnly);

        if (giveaways.isEmpty()) {
            event.reply("Keine Giveaways gefunden.").setEphemeral(true).queue();
            return;
        }

        EmbedBuilder eb = new EmbedBuilder();
        String title = "Giveaways";
        if (activeOnly != null) {
            title += activeOnly ? " (Aktiv)" : " (Beendet)";
        }
        eb.setTitle(title);
        eb.setColor(new Color(0x3498db));

        List<String[]> felder = new java.util.ArrayList<>();
        for (Giveaway g : giveaways) {
            long endEpoch = g.getEndTime().toInstant().getEpochSecond();
            String status = g.isEnded() ? "🔴 Beendet" : "🟢 Aktiv";
            String value = status
                    + "\n**Preis:** " + g.getPrize()
                    + "\n**Host:** <@" + g.getHostDiscordId() + ">"
                    + "\n**Endet:** <t:" + endEpoch + ":R>"
                    + "\n**Teilnehmer:** " + g.getEntryCount()
                    + "\n**Gewinner:** " + g.getWinnerCount();
            if (g.getWinners() != null && !g.getWinners().isEmpty()) {
                String winnerMentions = java.util.Arrays.stream(g.getWinners().split(","))
                        .map(id -> "<@" + id.trim() + ">")
                        .collect(Collectors.joining(", "));
                value += "\n**Gewonnen:** " + winnerMentions;
            }
            felder.add(new String[]{"ID: " + g.getId(), lostmanager.util.LangeListe.feldwert(value)});
        }

        int passt = lostmanager.util.LangeListe.passendeFelder(felder, title.length());
        for (int i = 0; i < passt; i++) {
            eb.addField(felder.get(i)[0], felder.get(i)[1], false);
        }
        if (passt < felder.size()) {
            eb.setFooter("… und " + (felder.size() - passt) + " weitere (ältere) – mit „type“ lässt sich filtern");
        }

        event.replyEmbeds(eb.build()).queue();
    }

    // ─── Preis ändern ────────────────────────────────────────────────

    private void handleSetPrize(SlashCommandInteractionEvent event) {
        long giveawayId = event.getOption("giveaway_id").getAsLong();
        Giveaway giveaway = Giveaway.getById(giveawayId);

        if (giveaway == null) {
            event.reply("❌ Giveaway mit ID `" + giveawayId + "` nicht gefunden.").setEphemeral(true).queue();
            return;
        }

        if (!darfGiveawayAendern(event, giveaway)) {
            event.reply("❌ Keine Berechtigung! Das kann nur der Host dieses Giveaways oder ein Admin.")
                    .setEphemeral(true).queue();
            return;
        }

        if (giveaway.isEnded()) {
            event.reply("❌ Dieses Giveaway ist bereits beendet, der Preis lässt sich nicht mehr ändern.")
                    .setEphemeral(true).queue();
            return;
        }

        String neu = event.getOption("prize").getAsString().trim();
        if (neu.isEmpty()) {
            event.reply("❌ Der Preis darf nicht leer sein.").setEphemeral(true).queue();
            return;
        }
        if (neu.length() > 200) {
            // wie bei create: der Preis ist der Embed-Titel (Discord: höchstens 256 Zeichen)
            event.reply("❌ Der Preis darf höchstens 200 Zeichen lang sein.").setEphemeral(true).queue();
            return;
        }
        String alt = giveaway.getPrize();
        if (neu.equals(alt)) {
            event.reply("Der Preis lautet bereits **" + alt + "**.").setEphemeral(true)
                    .setAllowedMentions(KEINE_PINGS).queue();
            return;
        }

        if (!giveaway.setPrize(neu)) {
            event.reply("❌ Fehler beim Speichern des neuen Preises (evtl. ist das Giveaway gerade beendet worden).")
                    .setEphemeral(true).queue();
            return;
        }

        // Der Preis ist der Titel der Giveaway-Nachricht.
        editGiveawayMessage(giveaway, event.getJDA(), null);

        event.reply("✅ Preis geändert: **" + alt + "** → **" + neu + "**").setEphemeral(true)
                .setAllowedMentions(KEINE_PINGS).queue();
    }

    // ─── Teilnahmeregeln: block / unblock / restrict / unrestrict ────

    /** Antwort nach deferReply(true): nur für den Aufrufer, ohne Pings, höchstens 2000 Zeichen. */
    private static void antworten(SlashCommandInteractionEvent event, String text) {
        antworten(event.getHook(), text);
    }

    /** Ebenso nach deferEdit(); ohne {@code zeilen} verschwinden Menü und Knöpfe. */
    static void antworten(InteractionHook hook, String text, LayoutComponent... zeilen) {
        hook.editOriginal(kuerzen(text, 2000)).setComponents(zeilen).setAllowedMentions(KEINE_PINGS).queue();
    }

    /** Nach dem Aufschieben: Datenbank und Rollen-Abfragen nicht im JDA-Ereignis-Thread. */
    static void imHintergrund(InteractionHook hook, Runnable aufgabe) {
        try {
            langsam.execute(() -> {
                try {
                    aufgabe.run();
                } catch (RuntimeException e) {
                    System.err.println("Giveaway-Regeln: " + e);
                    antworten(hook, "❌ Da ist etwas schiefgegangen. Sieh mit `/giveaway participants` nach, was gilt, "
                            + "und versuch es dann noch einmal.");
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            antworten(hook, "❌ Der Bot startet gerade neu. Nichts geändert – bitte gleich noch einmal versuchen.");
        }
    }

    /**
     * Gemeinsamer Anfang der Regel-Befehle und jedes Menü-/Knopfklicks dazu (nach dem Aufschieben):
     * Giveaway da, Recht wie setwinners, noch nicht beendet. {@code null}, wenn schon geantwortet wurde.
     */
    static Giveaway vorpruefen(InteractionHook hook, String userId, Member member, long giveawayId) {
        Giveaway giveaway = Giveaway.getById(giveawayId);
        if (giveaway == null) {
            antworten(hook, "❌ Giveaway mit ID `" + giveawayId + "` nicht gefunden.");
            return null;
        }
        if (!darfGiveawayAendern(userId, member, giveaway)) {
            antworten(hook, "❌ Keine Berechtigung! Das kann nur der Host dieses Giveaways oder ein Admin.");
            return null;
        }
        if (giveaway.isEnded()) {
            antworten(hook, "❌ Dieses Giveaway ist bereits beendet – Teilnahmeregeln lassen sich nur bei laufenden ändern.");
            return null;
        }
        return giveaway;
    }

    /** block/unblock/restrict/unrestrict: aufschieben, im Hintergrund vorprüfen, dann weiter. */
    private static void regelBefehl(SlashCommandInteractionEvent event, java.util.function.Consumer<Giveaway> weiter) {
        event.deferReply(true).queue();
        imHintergrund(event.getHook(), () -> {
            Giveaway giveaway = vorpruefen(event.getHook(), event.getUser().getId(), event.getMember(),
                    event.getOption("giveaway_id").getAsLong());
            if (giveaway != null) weiter.accept(giveaway);
        });
    }

    /** Ohne Rolle/Nutzer kommt das Auswahlmenü, sonst direkt (mit Vorschau, falls es Teilnehmer trifft). */
    private void handleBlock(SlashCommandInteractionEvent event) {
        regelBefehl(event, g -> GiveawayAuswahl.starten(event, g, GiveawayAuswahl.Modus.BLOCK));
    }

    private void handleRestrict(SlashCommandInteractionEvent event) {
        regelBefehl(event, g -> GiveawayAuswahl.starten(event, g, GiveawayAuswahl.Modus.RESTRICT));
    }

    private void handleUnblock(SlashCommandInteractionEvent event) {
        regelBefehl(event, g -> unblock(event, g));
    }

    private void handleUnrestrict(SlashCommandInteractionEvent event) {
        regelBefehl(event, g -> unrestrict(event, g));
    }

    private static void unblock(SlashCommandInteractionEvent event, Giveaway giveaway) {
        String[] eintrag = eintragLesen(event.getOption("eintrag").getAsString());
        if (eintrag == null) {
            antworten(event, "❌ Bitte einen Eintrag aus der Vorschlagsliste wählen (oder eine Nutzer-/Rollen-ID angeben).");
            return;
        }
        JDA jda = event.getJDA();
        Guild guild = guildVon(giveaway, jda);
        String id = eintrag[1];
        synchronized (GiveawayAuswahl.schloss(giveaway.getId())) {
            int r = -2;
            String was = null;
            if (!"rolle".equals(eintrag[0])) {
                r = GiveawayRegel.entfernen(giveaway.getId(), GiveawayRegel.Art.SPERRE_NUTZER, id);
                was = anzeigename(guild, jda, id);
            }
            if (r <= 0 && !"nutzer".equals(eintrag[0])) {
                int rr = GiveawayRegel.entfernen(giveaway.getId(), GiveawayRegel.Art.SPERRE_ROLLE, id);
                if (rr != 0 || r == -2) {
                    r = rr;
                    was = "<@&" + id + ">";
                }
            }
            if (r < 0) {
                antworten(event, "❌ Fehler beim Aufheben der Sperre. Bitte erneut versuchen.");
            } else if (r == 0) {
                antworten(event, "ℹ️ Dafür gibt es bei diesem Giveaway keine Sperre.");
            } else {
                GiveawayAuswahl.Rueckkehr zurueck = GiveawayAuswahl.zurueckholen(giveaway, jda);
                antworten(event, "✅ Sperre aufgehoben: " + was + "\n" + zurueck.text(guild, jda, true));
                if (!zurueck.wieder().isEmpty()) editGiveawayMessage(giveaway, jda, null);
            }
        }
    }

    /**
     * Liest den Wert von {@code unblock eintrag}: „nutzer:ID“ / „rolle:ID“ aus dem Autocomplete,
     * eine Erwähnung (&lt;@ID&gt;, &lt;@&amp;ID&gt;) oder eine bloße ID (dann beide Arten).
     *
     * @return {art, id} mit art „nutzer“, „rolle“ oder „beides“; null = unlesbar
     */
    static String[] eintragLesen(String wert) {
        if (wert == null) return null;
        String w = wert.trim();
        Matcher m = Pattern.compile("^(nutzer|rolle):(\\d{15,20})$").matcher(w);
        if (m.matches()) return new String[]{m.group(1), m.group(2)};
        m = Pattern.compile("^<@&(\\d{15,20})>$").matcher(w);
        if (m.matches()) return new String[]{"rolle", m.group(1)};
        m = Pattern.compile("^<@!?(\\d{15,20})>$").matcher(w);
        if (m.matches()) return new String[]{"nutzer", m.group(1)};
        if (w.matches("\\d{15,20}")) return new String[]{"beides", w};
        return null;
    }

    private static void unrestrict(SlashCommandInteractionEvent event, Giveaway giveaway) {
        JDA jda = event.getJDA();
        Guild guild = guildVon(giveaway, jda);
        OptionMapping rolleOpt = event.getOption("rolle");
        OptionMapping nutzerOpt = event.getOption("nutzer");
        long id = giveaway.getId();
        synchronized (GiveawayAuswahl.schloss(id)) {
            StringBuilder sb = new StringBuilder();
            boolean geaendert = false;
            if (rolleOpt == null && nutzerOpt == null) {
                int n = GiveawayRegel.erlaubtListeEntfernen(id);
                if (n < 0) {
                    antworten(event, "❌ Fehler beim Aufheben der Beschränkung. Bitte erneut versuchen.");
                    return;
                }
                if (n == 0) {
                    antworten(event, "ℹ️ Dieses Giveaway hatte keine Beschränkung.");
                    return;
                }
                geaendert = true;
                sb.append("✅ Beschränkung aufgehoben.");
            } else {
                if (rolleOpt != null) {
                    String r = rolleOpt.getAsRole().getId();
                    geaendert |= vonErlaubtListe(id, GiveawayRegel.Art.ERLAUBT_ROLLE, r, "<@&" + r + ">", sb);
                }
                if (nutzerOpt != null) {
                    String n = nutzerOpt.getAsUser().getId();
                    geaendert |= vonErlaubtListe(id, GiveawayRegel.Art.ERLAUBT_NUTZER, n, anzeigename(guild, jda, n), sb);
                }
                if (!geaendert) {
                    antworten(event, sb.toString().trim());
                    return;
                }
            }

            Regeln regeln = GiveawayRegel.laden(id);
            if (regeln != null && regeln.beschraenkt()) {
                sb.append("\nWeiter erlaubt: ").append(erlaubteText(regeln, guild, jda, 400));
            } else if (regeln != null) {
                sb.append("\nJetzt darf wieder jeder teilnehmen (Sperren gelten weiter).");
            }
            GiveawayAuswahl.Rueckkehr zurueck = GiveawayAuswahl.zurueckholen(giveaway, jda);
            sb.append("\n").append(zurueck.text(guild, jda, true));
            if (regeln != null && regeln.beschraenkt()) {
                // Einen Eintrag von mehreren zu streichen verschärft die Regel. Ausgetragen wird hier
                // niemand (kein Rauswurf ohne Vorschau), die Auslosung lässt sie aus – aber sagen.
                List<String> entries = GiveawayEntry.laden(id);
                int raus = entries == null ? 0
                        : GiveawayAuswahl.pruefen(giveaway, regeln, entries, jda).unpassend().size();
                if (raus > 0) {
                    sb.append("\n⚠️ ").append(raus).append(raus == 1 ? " Teilnehmer erfüllt" : " Teilnehmer erfüllen")
                            .append(" die Regeln damit nicht mehr: noch eingetragen, bei der Auslosung aber nicht im Topf.");
                }
            }
            antworten(event, sb.toString().trim());
            editGiveawayMessage(giveaway, jda, null);
        }
    }

    /** Ein Eintrag weg von der Erlaubt-Liste, Ergebnis als Zeile in {@code sb}; true = entfernt. */
    private static boolean vonErlaubtListe(long giveawayId, GiveawayRegel.Art art, String id, String name, StringBuilder sb) {
        int r = GiveawayRegel.entfernen(giveawayId, art, id);
        sb.append(r < 0 ? "❌ Fehler beim Entfernen von " + name + ". Bitte erneut versuchen.\n"
                : r == 0 ? "ℹ️ " + name + " steht nicht auf der Erlaubt-Liste.\n"
                        : "✅ " + name + " von der Erlaubt-Liste genommen.\n");
        return r > 0;
    }

    /**
     * Rolle für block/restrict/create brauchbar? @everyone hat Discord in {@code Member.getRoles()}
     * nie – als Erlaubt-Rolle sperrte sie also alle aus, als Sperre wäre sie ein verstecktes „end“.
     *
     * @return Fehlermeldung oder null
     */
    static String rollenProblem(Role rolle, Guild giveawayGuild, boolean erlauben) {
        if (rolle.isPublicRole()) {
            return erlauben ? "❌ @everyone hat ohnehin jeder – eine Beschränkung darauf ergibt keinen Sinn."
                    : "❌ @everyone lässt sich nicht sperren – zum Schließen gibt es `/giveaway end`.";
        }
        if (giveawayGuild != null && rolle.getGuild() != null
                && !giveawayGuild.getId().equals(rolle.getGuild().getId())) {
            return "❌ Diese Rolle gehört zu einem anderen Server als das Giveaway.";
        }
        return null;
    }

    // ─── Beitreten (Knopf und addparticipant) ───────────────────────

    enum Stand { AUFGENOMMEN, SCHON_DABEI, ABGELEHNT, FEHLER }

    record Beitritt(Stand stand, Ergebnis ergebnis, Regeln regeln) {}

    /**
     * Prüfen und eintragen. Rennen mit einem gleichzeitigen block/restrict: Dessen Aufräumen
     * kann die Teilnehmer gelesen haben, bevor dieser Eintrag stand, und ihn so verpassen.
     * Darum nach dem Eintragen die Regeln frisch lesen – haben sie sich geändert, erneut prüfen
     * und notfalls wieder austragen. (Regel wird vor dem Aufräumen geschrieben, das Aufräumen
     * liest vor unserem Eintrag, wir lesen nach unserem Eintrag: einer von beiden sieht es.)
     * Die Ziehung prüft ohnehin noch einmal.
     */
    static Beitritt beitreten(long giveawayId, String discordId, Function<String, Rollenstand> rollen) {
        Regeln regeln = GiveawayRegel.laden(giveawayId);
        Ergebnis e = GiveawayTeilnahme.pruefe(regeln, discordId, rollen);
        if (!e.darf()) {
            return new Beitritt(Stand.ABGELEHNT, e, regeln);
        }
        if (GiveawayEntry.hasEntry(giveawayId, discordId)) {
            return new Beitritt(Stand.SCHON_DABEI, e, regeln);
        }
        if (!GiveawayEntry.addEntry(giveawayId, discordId)) {
            // Doppelklick: der andere Klick war schneller (Primärschlüssel)
            return new Beitritt(GiveawayEntry.hasEntry(giveawayId, discordId) ? Stand.SCHON_DABEI : Stand.FEHLER, e, regeln);
        }
        Regeln danach = GiveawayRegel.laden(giveawayId);
        if (!Objects.equals(regeln, danach)) {
            Ergebnis e2 = GiveawayTeilnahme.pruefe(danach, discordId, rollen);
            if (!e2.darf()) {
                GiveawayEntry.removeEntry(giveawayId, discordId);
                return new Beitritt(Stand.ABGELEHNT, e2, danach);
            }
        }
        return new Beitritt(Stand.AUFGENOMMEN, e, regeln);
    }

    static String ablehnungFuerTeilnehmer(Beitritt b) {
        return switch (b.ergebnis()) {
            case GESPERRT -> "❌ Du bist von diesem Giveaway ausgeschlossen.";
            case NICHT_ERLAUBT -> b.regeln().erlaubteRollen().isEmpty()
                    ? "❌ An diesem Giveaway können nur ausgewählte Nutzer teilnehmen."
                    : "❌ An diesem Giveaway kann nur teilnehmen, wer eine dieser Rollen hat"
                            + (b.regeln().erlaubteNutzer().isEmpty() ? "" : " oder eigens ausgewählt wurde") + ": "
                            + rollenErwaehnungen(b.regeln().erlaubteRollen(), 1500);
            case KEIN_MITGLIED -> "❌ Teilnehmen kann nur, wer auf dem Server ist.";
            default -> "⚠️ Deine Teilnahme ließ sich gerade nicht prüfen. Bitte versuch es gleich noch einmal.";
        };
    }

    static String ablehnungFuerHost(Beitritt b, String name) {
        return switch (b.ergebnis()) {
            case GESPERRT -> "❌ " + name + " ist für dieses Giveaway gesperrt und wurde nicht hinzugefügt. "
                    + "Aufheben mit `/giveaway unblock`.";
            case NICHT_ERLAUBT -> "❌ " + name + (b.regeln().erlaubteRollen().isEmpty()
                    ? " steht nicht auf der Erlaubt-Liste"
                    : " hat keine der erlaubten Rollen (" + rollenErwaehnungen(b.regeln().erlaubteRollen(), 1500) + ")")
                    + " und wurde nicht hinzugefügt. Einzeln erlauben: `/giveaway restrict` mit `nutzer`.";
            case KEIN_MITGLIED -> "❌ " + name + " ist nicht auf dem Server. Bei diesem Giveaway gelten Rollenregeln – "
                    + "nicht hinzugefügt.";
            default -> "⚠️ Die Teilnahme von " + name + " ließ sich gerade nicht prüfen – nicht hinzugefügt. "
                    + "Bitte erneut versuchen.";
        };
    }

    // ─── Ziehung und Aufräumen ──────────────────────────────────────

    /** @param fehler gesetzt = nicht ziehen (Grund für Embed/Antwort) */
    record Auswahl(List<String> berechtigte, List<String> ausgeschlossen, String fehler) {}

    /** Versuche, unbekannte Rollen nachzuladen, bevor die Ziehung aufgibt; Pause dazwischen. */
    static int ziehungVersuche = 3;
    static long ziehungPauseMs = 3000;

    /**
     * Wer bei Ziehung/Reroll in den Topf darf. Ohne Regeln alle Teilnehmer, ohne eine einzige
     * Abfrage. Lassen sich Regeln oder Rollen nicht laden, wird NICHT gezogen.
     */
    static Auswahl berechtigteFuerZiehung(Giveaway giveaway, List<String> entries, JDA jda) {
        Regeln regeln = GiveawayRegel.laden(giveaway.getId());
        if (regeln == null) {
            return new Auswahl(List.of(), List.of(), "Die Teilnahmeregeln ließen sich nicht aus der Datenbank laden.");
        }
        if (regeln.leer()) {
            return new Auswahl(entries, List.of(), null);
        }
        Guild guild = regeln.brauchtRollen() ? guildVon(giveaway, jda) : null;
        Function<String, Rollenstand> rollen = id -> GiveawayTeilnahme.ausDiscord(guild, id);
        Map<String, Ergebnis> erg = GiveawayTeilnahme.pruefeAlle(regeln, entries, rollen);
        for (int v = 1; v < ziehungVersuche && !GiveawayTeilnahme.mit(erg, Ergebnis.UNBEKANNT).isEmpty(); v++) {
            try {
                Thread.sleep(ziehungPauseMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            for (String id : GiveawayTeilnahme.mit(erg, Ergebnis.UNBEKANNT)) {
                erg.put(id, GiveawayTeilnahme.pruefe(regeln, id, rollen));
            }
        }
        List<String> unbekannt = GiveawayTeilnahme.mit(erg, Ergebnis.UNBEKANNT);
        if (!unbekannt.isEmpty()) {
            return new Auswahl(List.of(), List.of(), guild == null
                    ? "Der Discord-Server des Giveaways war nicht erreichbar, die Rollen der Teilnehmer ließen sich nicht prüfen."
                    : unbekannt.size() + " von " + entries.size()
                            + " Teilnehmern ließen sich nicht prüfen (Discord lieferte ihre Rollen nicht).");
        }
        List<String> berechtigt = GiveawayTeilnahme.berechtigte(erg);
        List<String> raus = new ArrayList<>(entries);
        raus.removeAll(berechtigt);
        return new Auswahl(berechtigt, raus, null);
    }

    /** „A, B, C … und N weitere“ mit höchstens {@code max} Zeichen. */
    static String namensliste(List<String> ids, Guild guild, JDA jda, int max) {
        return aufzaehlen(ids.stream().map(id -> anzeigename(guild, jda, id)).toList(), max);
    }

    // ─── Anzeige-Helfer ─────────────────────────────────────────────

    /** Text der Regeln für die Teilnehmerliste (nur für Verwalter). */
    static String regelUebersicht(Regeln regeln, Guild guild, JDA jda) {
        if (regeln.leer()) {
            return "**Teilnahmeregeln** (nur für dich sichtbar): keine";
        }
        StringBuilder sb = new StringBuilder("**Teilnahmeregeln** (nur für dich sichtbar)");
        if (!regeln.erlaubteRollen().isEmpty()) {
            sb.append("\nNur für: ").append(rollenErwaehnungen(regeln.erlaubteRollen(), 500));
        }
        if (!regeln.erlaubteNutzer().isEmpty()) {
            sb.append(regeln.erlaubteRollen().isEmpty() ? "\nNur für diese Nutzer: " : "\nAußerdem erlaubte Nutzer: ")
                    .append(namensliste(new ArrayList<>(regeln.erlaubteNutzer()), guild, jda, 800));
        }
        if (!regeln.gesperrteRollen().isEmpty()) {
            sb.append("\nGesperrte Rollen: ").append(rollenErwaehnungen(regeln.gesperrteRollen(), 500));
        }
        if (!regeln.gesperrteNutzer().isEmpty()) {
            sb.append("\nGesperrte Nutzer: ").append(namensliste(new ArrayList<>(regeln.gesperrteNutzer()), guild, jda, 800));
        }
        return sb.toString();
    }

    /** „&lt;@&amp;a&gt;, &lt;@&amp;b&gt; … und N weitere“ – in Embeds und ohne AllowedMentions pingt das nicht. */
    static String rollenErwaehnungen(java.util.Collection<String> ids, int max) {
        return aufzaehlen(ids.stream().map(id -> "<@&" + id + ">").toList(), max);
    }

    /** Erlaubt-Liste fürs öffentliche Embed: Rollen und Nutzer als Erwähnung (Embeds pingen nicht). */
    static String erlaubteErwaehnungen(Regeln regeln, int max) {
        List<String> teile = new ArrayList<>();
        regeln.erlaubteRollen().forEach(id -> teile.add("<@&" + id + ">"));
        regeln.erlaubteNutzer().forEach(id -> teile.add("<@" + id + ">"));
        return aufzaehlen(teile, max);
    }

    /** Erlaubt-Liste für Antworten: Rollen als Erwähnung, Nutzer mit Namen. */
    static String erlaubteText(Regeln regeln, Guild guild, JDA jda, int max) {
        List<String> teile = new ArrayList<>();
        regeln.erlaubteRollen().forEach(id -> teile.add("<@&" + id + ">"));
        regeln.erlaubteNutzer().forEach(id -> teile.add(anzeigename(guild, jda, id)));
        return aufzaehlen(teile, max);
    }

    /** „a, b … und N weitere“, die Aufzählung selbst höchstens {@code max} Zeichen. */
    static String aufzaehlen(List<String> teile, int max) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < teile.size(); i++) {
            String teil = (i > 0 ? ", " : "") + teile.get(i);
            if (sb.length() + teil.length() > max) {
                sb.append(" … und ").append(teile.size() - i).append(" weitere");
                return sb.toString();
            }
            sb.append(teil);
        }
        return sb.toString();
    }

    static String rollenname(Guild guild, String id) {
        try {
            Role r = guild != null ? guild.getRoleById(id) : null;
            if (r != null) return r.getName();
        } catch (RuntimeException e) {
            // ungültige ID
        }
        return "gelöschte Rolle " + id;
    }

    /** Anzeigename ohne Ping und ohne Markdown-Effekte; notfalls die ID. */
    static String anzeigename(Guild guild, JDA jda, String id) {
        String name = null;
        try {
            Member m = guild != null ? guild.getMemberById(id) : null;
            if (m != null) {
                name = m.getEffectiveName();
            } else if (jda != null) {
                net.dv8tion.jda.api.entities.User u = jda.getUserById(id);
                if (u != null) name = u.getName();
            }
        } catch (RuntimeException e) {
            name = null;
        }
        return name != null ? MarkdownSanitizer.escape(name) : id;
    }

    /** Nur der Mitglieder-Zwischenspeicher (für Antworten ohne Aufschub). */
    static Rollenstand ausZwischenspeicher(Guild guild, String id) {
        if (guild == null) return Rollenstand.unbekannt();
        try {
            Member m = guild.getMemberById(id);
            return m != null ? Rollenstand.mitglied(m) : Rollenstand.keinMitglied();
        } catch (RuntimeException e) {
            return Rollenstand.unbekannt();
        }
    }

    /** Server des Giveaways über seinen Kanal; ist der weg, der Server des Bots. */
    static Guild guildVon(Giveaway giveaway, JDA jda) {
        JDA j = jda != null ? jda : Bot.getJda();
        if (j == null) return null;
        try {
            GuildChannel ch = giveaway.getChannelId() != null ? j.getGuildChannelById(giveaway.getChannelId()) : null;
            if (ch != null) return ch.getGuild();
            return Bot.guild_id != null ? j.getGuildById(Bot.guild_id) : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Kurze Kanalnachricht ohne jeden Ping (nennt nie Sperren). */
    private static void kanalHinweis(Giveaway giveaway, JDA jda, String text) {
        JDA j = jda != null ? jda : Bot.getJda();
        if (j == null || giveaway.getChannelId() == null) return;
        try {
            MessageChannel channel = j.getChannelById(MessageChannel.class, giveaway.getChannelId());
            if (channel == null) return;
            channel.sendMessage(kuerzen(text, 2000)).setAllowedMentions(KEINE_PINGS).queue(null,
                    err -> System.err.println("Giveaway-Hinweis nicht gesendet: " + err.getMessage()));
        } catch (Exception e) {
            System.err.println("Giveaway-Hinweis nicht gesendet: " + e.getMessage());
        }
    }

    // ─── Befehlsdefinition ──────────────────────────────────────────

    /** Höchstens 25 Unterbefehle erlaubt Discord je Befehl (GiveawayBefehlTest prüft das). */
    public static SlashCommandData befehl() {
        return Commands.slash("giveaway", "Giveaway-System")
                .addSubcommands(
                        new SubcommandData("create", "Erstelle ein neues Giveaway")
                                .addOption(OptionType.STRING, "duration", "Dauer (z.B. 30m, 2h, 5d)", true)
                                .addOption(OptionType.INTEGER, "winners", "Anzahl der Gewinner", true)
                                // Embed-Titel höchstens 256 Zeichen; länger warf erst NACH dem Anlegen (Review 09.12.2026)
                                .addOptions(new OptionData(OptionType.STRING, "prize", "Preis / Titel des Giveaways", true)
                                        .setMaxLength(200))
                                .addOption(OptionType.ROLE, "rolle",
                                        "Nur Mitglieder dieser Rolle dürfen teilnehmen (weitere mit /giveaway restrict)", false),
                        new SubcommandData("end", "Beende ein Giveaway")
                                .addOption(OptionType.INTEGER, "giveaway_id", "Die ID des Giveaways", true),
                        new SubcommandData("setwinners", "Aendert die Gewinneranzahl eines laufenden Giveaways")
                                .addOption(OptionType.INTEGER, "giveaway_id", "Die ID des Giveaways", true)
                                .addOption(OptionType.INTEGER, "winners", "Neue Anzahl der Gewinner", true),
                        new SubcommandData("setduration", "Aendert das Ende eines laufenden Giveaways (neue Dauer ab JETZT gerechnet)")
                                .addOption(OptionType.INTEGER, "giveaway_id", "Die ID des Giveaways", true)
                                .addOption(OptionType.STRING, "duration", "Neue Restdauer ab jetzt (z.B. 30m, 2h, 5d)", true),
                        new SubcommandData("setprize", "Ändert den Preis (Titel) eines laufenden Giveaways")
                                .addOption(OptionType.INTEGER, "giveaway_id", "Die ID des Giveaways", true)
                                .addOptions(new OptionData(OptionType.STRING, "prize", "Neuer Preis / Titel", true)
                                        .setMaxLength(200)),
                        new SubcommandData("participants", "Zeige die Teilnehmer eines Giveaways")
                                .addOption(OptionType.INTEGER, "giveaway_id", "Die ID des Giveaways", true),
                        new SubcommandData("list", "Liste alle Giveaways auf")
                                .addOptions(new OptionData(OptionType.STRING, "type", "Filter nach Status", false)
                                        .addChoice("Aktiv", "Active")
                                        .addChoice("Beendet", "Inactive")),
                        new SubcommandData("reroll", "Lost ein neues Set an Gewinnern aus, auch wenn es beendet ist")
                                .addOption(OptionType.INTEGER, "giveaway_id", "Die ID des Giveaways", true)
                                .addOption(OptionType.STRING, "who", "Gewinner, der ersetzt werden soll", false, true),
                        new SubcommandData("addparticipant", "Fügt einen Teilnehmer manuell hinzu")
                                .addOption(OptionType.INTEGER, "giveaway_id", "Die ID des Giveaways", true)
                                .addOption(OptionType.USER, "who", "Der Discord User, der hinzugefügt werden soll", true),
                        new SubcommandData("removeparticipant", "Entfernt einen Teilnehmer manuell")
                                .addOption(OptionType.INTEGER, "giveaway_id", "Die ID des Giveaways", true)
                                .addOption(OptionType.STRING, "who", "Der Teilnehmer, der entfernt werden soll", true, true),
                        new SubcommandData("block", "Sperrt Nutzer/Rollen für ein laufendes Giveaway (ohne Angabe: Auswahlmenü für mehrere)")
                                .addOption(OptionType.INTEGER, "giveaway_id", "Die ID des Giveaways", true)
                                .addOption(OptionType.USER, "nutzer", "Nutzer, der nicht teilnehmen darf", false)
                                .addOption(OptionType.ROLE, "rolle", "Rolle, deren Mitglieder nicht teilnehmen dürfen", false),
                        new SubcommandData("unblock", "Hebt eine Sperre eines laufenden Giveaways auf")
                                .addOption(OptionType.INTEGER, "giveaway_id", "Die ID des Giveaways", true)
                                .addOption(OptionType.STRING, "eintrag", "Die Sperre, die aufgehoben werden soll", true, true),
                        new SubcommandData("restrict", "Teilnahme nur für bestimmte Rollen/Nutzer (ohne Angabe: Auswahlmenü für mehrere)")
                                .addOption(OptionType.INTEGER, "giveaway_id", "Die ID des Giveaways", true)
                                .addOption(OptionType.ROLE, "rolle", "Rolle, die teilnehmen darf (mehrere: weglassen, dann kommt ein Menü)", false)
                                .addOption(OptionType.USER, "nutzer", "Nutzer, der unabhängig von Rollen teilnehmen darf", false),
                        new SubcommandData("unrestrict", "Hebt die Beschränkung auf (ohne Angabe: ganz) und holt Entfernte zurück")
                                .addOption(OptionType.INTEGER, "giveaway_id", "Die ID des Giveaways", true)
                                .addOption(OptionType.ROLE, "rolle", "Nur diese Rolle von der Erlaubt-Liste nehmen", false)
                                .addOption(OptionType.USER, "nutzer", "Nur diesen Nutzer von der Erlaubt-Liste nehmen", false));
    }

    // ─── Button Interaction Handler ──────────────────────────────────

    @Override
    public void onButtonInteraction(@javax.annotation.Nonnull ButtonInteractionEvent event) {
        String id = event.getComponentId();
        if (!id.startsWith("giveaway_")) return;

        if (id.startsWith("giveaway_join_")) {
            handleJoinButton(event);
        } else if (id.startsWith("giveaway_endroll_")) {
            handleEndRollButton(event);
        } else if (id.startsWith("giveaway_endclose_")) {
            handleEndCloseButton(event);
        } else if (id.startsWith(GiveawayAuswahl.JA) || id.startsWith(GiveawayAuswahl.NEIN)) {
            GiveawayAuswahl.knopf(event);
        }
    }

    /** Auswahlmenü von {@code /giveaway restrict} und {@code block} ohne Angabe. */
    @Override
    public void onEntitySelectInteraction(@javax.annotation.Nonnull EntitySelectInteractionEvent event) {
        if (event.getComponentId().startsWith(GiveawayAuswahl.MENUE)) {
            GiveawayAuswahl.gewaehlt(event);
        }
    }

    private void handleJoinButton(ButtonInteractionEvent event) {
        String idStr = event.getComponentId().substring("giveaway_join_".length());
        long giveawayId;
        try {
            giveawayId = Long.parseLong(idStr);
        } catch (NumberFormatException e) {
            event.reply("❌ Ungültige Giveaway-ID.").setEphemeral(true).queue();
            return;
        }

        Giveaway giveaway = Giveaway.getById(giveawayId);
        if (giveaway == null) {
            event.reply("❌ Dieses Giveaway existiert nicht mehr.").setEphemeral(true).queue();
            return;
        }

        if (giveaway.isEnded()) {
            event.reply("❌ Dieses Giveaway ist bereits beendet.").setEphemeral(true).queue();
            return;
        }

        String discordId = event.getUser().getId();
        // Die Rollen kommen mit dem Knopfdruck von Discord mit – keine Abfrage nötig.
        Member member = event.getMember();
        Beitritt b = beitreten(giveawayId, discordId,
                id -> member != null ? Rollenstand.mitglied(member) : Rollenstand.unbekannt());
        switch (b.stand()) {
            case ABGELEHNT -> event.reply(ablehnungFuerTeilnehmer(b)).setEphemeral(true)
                    .setAllowedMentions(KEINE_PINGS).queue();
            case SCHON_DABEI -> event.reply("Du nimmst bereits an diesem Giveaway teil!").setEphemeral(true).queue();
            case FEHLER -> event.reply("❌ Fehler beim Beitreten. Bitte versuche es erneut.").setEphemeral(true).queue();
            case AUFGENOMMEN -> {
                event.reply("Du nimmst nun am Giveaway **" + giveaway.getPrize() + "** teil! 🎉")
                        .setEphemeral(true).setAllowedMentions(KEINE_PINGS).queue();
                editGiveawayMessage(giveaway, event.getJDA(), null);
            }
        }
    }

    private void handleEndRollButton(ButtonInteractionEvent event) {
        String idStr = event.getComponentId().substring("giveaway_endroll_".length());
        long giveawayId;
        try {
            giveawayId = Long.parseLong(idStr);
        } catch (NumberFormatException e) {
            event.reply("❌ Ungültige Giveaway-ID.").setEphemeral(true).queue();
            return;
        }

        // Permission check: only admins or giveaway role
        User user = new User(event.getUser().getId()).refreshData();
        boolean hasRole = event.getMember() != null && event.getMember().getRoles().stream()
                .anyMatch(r -> r.getId().equals(GIVEAWAY_ROLE_ID));
        if (!user.isAdmin() && !hasRole) {
            event.reply("❌ Keine Berechtigung!").setEphemeral(true).queue();
            return;
        }

        event.deferEdit().queue();

        // Mit Rollenregeln fragt die Ziehung ggf. Discord (bis zu einigen Sekunden je Mitglied) –
        // nicht im Ereignis-Thread von JDA, sonst steht jede andere Interaktion so lange still.
        JDA jda = event.getJDA();
        langsam.execute(() -> {
            String ergebnis;
            try {
                ergebnis = rollAndEndGiveaway(giveawayId, jda);
            } catch (RuntimeException e) {
                System.err.println("Giveaway " + giveawayId + ": Auslosen per Knopf fehlgeschlagen: " + e.getMessage());
                ergebnis = "❌ Beim Auslosen ist ein Fehler aufgetreten.";
            }
            event.getHook().editOriginal(ergebnis).setComponents().setEmbeds().setAllowedMentions(KEINE_PINGS).queue();
        });
    }

    private void handleEndCloseButton(ButtonInteractionEvent event) {
        String idStr = event.getComponentId().substring("giveaway_endclose_".length());
        long giveawayId;
        try {
            giveawayId = Long.parseLong(idStr);
        } catch (NumberFormatException e) {
            event.reply("❌ Ungültige Giveaway-ID.").setEphemeral(true).queue();
            return;
        }

        // Permission check
        User user = new User(event.getUser().getId()).refreshData();
        boolean hasRole = event.getMember() != null && event.getMember().getRoles().stream()
                .anyMatch(r -> r.getId().equals(GIVEAWAY_ROLE_ID));
        if (!user.isAdmin() && !hasRole) {
            event.reply("❌ Keine Berechtigung!").setEphemeral(true).queue();
            return;
        }

        event.deferEdit().queue();

        Giveaway giveaway = Giveaway.getById(giveawayId);
        if (giveaway == null || giveaway.isEnded()) {
            event.getHook().editOriginal("❌ Giveaway nicht gefunden oder bereits beendet.").setComponents().setEmbeds().queue();
            return;
        }

        giveaway.end(null);

        // Edit the original giveaway embed
        editGiveawayMessage(giveaway, event.getJDA(), null);

        event.getHook().editOriginal("✅ Giveaway wurde ohne Gewinner geschlossen.").setComponents().setEmbeds().queue();
    }

    // ─── Shared Roll & End Logic ─────────────────────────────────────

    /**
     * Roll winners for a giveaway and end it. Edits the embed and pings winners.
     * This is called both from the manual "end" button and from the periodic check.
     */
    /**
     * @return Text für den, der per Knopf ausgelost hat (der Timer ignoriert ihn)
     */
    public static String rollAndEndGiveaway(long giveawayId, JDA jda) {
        Giveaway giveaway = Giveaway.getById(giveawayId);
        if (giveaway == null || giveaway.isEnded()) return "ℹ️ Das Giveaway war schon beendet – nichts ausgelost.";

        // Die Zeile beanspruchen, **bevor** gezogen wird. Das isEnded() oben ist
        // nur die billige Vorabsage; verlassen darf man sich allein auf das
        // bedingte UPDATE, weil zwischen Lesen und Schreiben ein zweiter
        // Aufruf liegen kann. Am 22.09.2026 lagen dort neunzehn: dieselbe
        // Verlosung wurde neunzehnmal ausgelost und jedes Mal wurden andere
        // Gewinner angepingt.
        if (!giveaway.claimEnding()) {
            System.out.println("Giveaway " + giveawayId + " wurde bereits beendet, dieser Lauf zieht nicht.");
            return "ℹ️ Das Giveaway war schon beendet – nichts ausgelost.";
        }

        List<String> entries = new ArrayList<>(giveaway.getEntryDiscordIds());

        if (entries.isEmpty()) {
            // No participants — close without winners
            editGiveawayMessage(giveaway, jda, null);
            return "✅ Giveaway beendet – es gab keine Teilnehmer.";
        }

        // Teilnahmeregeln: dieselbe Prüfstelle wie Knopf, addparticipant und reroll. Ohne Regeln
        // ist pool == entries und es wird nichts nachgeschlagen (alte Giveaways wie bisher).
        Auswahl auswahl = berechtigteFuerZiehung(giveaway, entries, jda);
        if (auswahl.fehler() != null) {
            // Nicht still ziehen: lieber gar nicht als unter Ungeprüften. Beendet bleibt es,
            // damit der Timer nicht erneut zuschlägt; nachgeholt wird mit /giveaway reroll.
            System.err.println("Giveaway " + giveawayId + " nicht ausgelost: " + auswahl.fehler());
            editGiveawayMessage(giveaway, jda, null, "⚠️ Nicht ausgelost: " + auswahl.fehler() + " " + NACHHOLEN);
            kanalHinweis(giveaway, jda, "⚠️ Das Giveaway **" + giveaway.getPrize() + "** konnte nicht ausgelost werden: "
                    + auswahl.fehler() + " " + NACHHOLEN);
            return "⚠️ Beendet, aber NICHT ausgelost: " + auswahl.fehler() + " " + NACHHOLEN;
        }
        List<String> pool = new ArrayList<>(auswahl.berechtigte());
        if (pool.isEmpty()) {
            System.out.println("Giveaway " + giveawayId + ": keiner der " + entries.size()
                    + " Teilnehmer erfüllt die Teilnahmeregeln, geschlossen ohne Gewinner.");
            editGiveawayMessage(giveaway, jda, null,
                    "Geschlossen, keine Gewinner: kein Teilnehmer erfüllt die Teilnahmeregeln.");
            return "✅ Giveaway beendet – keiner der " + entries.size()
                    + " Teilnehmer erfüllt die Teilnahmeregeln, also keine Gewinner.";
        }

        // Shuffle and pick winners
        Collections.shuffle(pool);
        int winnersToPick = Math.min(giveaway.getWinnerCount(), pool.size());
        List<String> winnerIds = pool.subList(0, winnersToPick);

        giveaway.setWinners(String.join(",", winnerIds));

        // Edit the giveaway embed
        editGiveawayMessage(giveaway, jda, winnerIds);

        // Ping winners in the channel
        pingWinners(giveaway, jda, winnerIds);
        int raus = auswahl.ausgeschlossen().size();
        return "✅ Giveaway wurde ausgelost und beendet." + (raus == 0 ? ""
                : " (" + raus + " Teilnehmer erfüllten die Teilnahmeregeln nicht und waren nicht im Topf.)");
    }

    /** Wer nachlosen kann – reroll dürfen Admins und die Giveaway-Rolle, nicht jeder Host. */
    static final String NACHHOLEN = "Nachholen mit `/giveaway reroll` (Admins/Giveaway-Rolle).";

    // ─── Embed Builders ──────────────────────────────────────────────

    private static EmbedBuilder buildGiveawayEmbed(Giveaway giveaway, long endEpochSeconds,
                                                     boolean ended, List<String> winnerIds) {
        return buildGiveawayEmbed(giveaway, endEpochSeconds, ended, winnerIds, null);
    }

    /** @param status Text für „Status“, wenn ohne Gewinner geschlossen; null = Standardtext */
    static EmbedBuilder buildGiveawayEmbed(Giveaway giveaway, long endEpochSeconds,
                                                     boolean ended, List<String> winnerIds, String status) {
        EmbedBuilder eb = new EmbedBuilder();
        eb.setTitle(giveaway.getPrize());
        eb.setDescription("Klick den Knopf, um dem Giveaway beizutreten!");

        eb.addField("Endet", "<t:" + endEpochSeconds + ":R> (<t:" + endEpochSeconds + ":f>)", false);
        eb.addField("Host", "<@" + giveaway.getHostDiscordId() + ">", true);
        eb.addField("Gewinner", String.valueOf(giveaway.getWinnerCount()), true);
        eb.addField("Teilnehmer", String.valueOf(giveaway.getEntryCount()), true);
        // Die Erlaubt-Liste ist öffentlich (wer mitmachen darf, soll es sehen); Erwähnungen in
        // einem Embed pingen nicht. Sperren stehen hier bewusst NIE.
        Regeln regeln = GiveawayRegel.laden(giveaway.getId());
        if (regeln != null && regeln.beschraenkt()) {
            eb.addField("Teilnahme nur für", erlaubteErwaehnungen(regeln, 1000), false);
        }
        eb.setFooter("Giveaway-ID: " + giveaway.getId());

        if (ended) {
            eb.setColor(Color.RED);
            if (winnerIds != null && !winnerIds.isEmpty()) {
                String winnerMentions = winnerIds.stream()
                        .map(wid -> "<@" + wid + ">")
                        .collect(Collectors.joining(", "));
                eb.addField("Geschlossen, Gewinner:", winnerMentions, false);
            } else {
                eb.addField("Status", status != null ? status : "Geschlossen, keine Gewinner.", false);
            }
            eb.setDescription("Dieses Giveaway ist beendet.");
        } else {
            eb.setColor(new Color(0x2ecc71));
        }

        return eb;
    }

    static void editGiveawayMessage(Giveaway giveaway, JDA jda, List<String> winnerIds) {
        editGiveawayMessage(giveaway, jda, winnerIds, null);
    }

    private static void editGiveawayMessage(Giveaway giveaway, JDA jda, List<String> winnerIds, String status) {
        if (giveaway.getChannelId() == null || giveaway.getMessageId() == null) return;

        JDA finalJda = jda != null ? jda : lostmanager.Bot.getJda();
        if (finalJda == null) {
            System.err.println("Error editing giveaway message: JDA is null.");
            return;
        }

        try {
            MessageChannel channel = finalJda.getChannelById(MessageChannel.class, giveaway.getChannelId());
            if (channel == null) return;

            long endEpoch = giveaway.getEndTime().toInstant().getEpochSecond();
            EmbedBuilder eb = buildGiveawayEmbed(giveaway, endEpoch, giveaway.isEnded(), winnerIds, status);

            channel.retrieveMessageById(giveaway.getMessageId()).queue(msg -> {
                Button joinButton = Button.success("giveaway_join_" + giveaway.getId(), "Teilnehmen")
                        .withEmoji(Emoji.fromUnicode("🎉"));
                if (giveaway.isEnded()) {
                    joinButton = joinButton.asDisabled();
                }

                msg.editMessageEmbeds(eb.build())
                        .setActionRow(joinButton)
                        .queue();
            }, err -> System.err.println("Could not edit giveaway message " + giveaway.getMessageId() + ": " + err.getMessage()));
        } catch (Exception e) {
            System.err.println("Error editing giveaway message: " + e.getMessage());
        }
    }

    private static void pingWinners(Giveaway giveaway, JDA jda, List<String> winnerIds) {
        if (giveaway.getChannelId() == null || winnerIds == null || winnerIds.isEmpty()) return;

        JDA finalJda = jda != null ? jda : lostmanager.Bot.getJda();
        if (finalJda == null) {
            System.err.println("Error pinging giveaway winners: JDA is null.");
            return;
        }

        try {
            MessageChannel channel = finalJda.getChannelById(MessageChannel.class, giveaway.getChannelId());
            if (channel == null) return;

            String mentions = winnerIds.stream()
                    .map(wid -> "<@" + wid + ">")
                    .collect(Collectors.joining(", "));
            // Gepingt werden genau die Gewinner – nicht, was im (per setprize änderbaren) Preis steht.
            String[] nurGewinner = winnerIds.toArray(String[]::new);
            if(winnerIds.size() == 1) {
                channel.sendMessage("🎉 Herzlichen Glückwunsch " + mentions
                        + "! Du bist der Gewinner von **" + giveaway.getPrize() + "**")
                        .setAllowedMentions(KEINE_PINGS).mentionUsers(nurGewinner).queue();
            } else {
                channel.sendMessage("🎉 Herzlichen Glückwunsch " + mentions
                        + "! Ihr seid die Gewinner von **" + giveaway.getPrize() + "**")
                        .setAllowedMentions(KEINE_PINGS).mentionUsers(nurGewinner).queue();
            }
        } catch (Exception e) {
            System.err.println("Error pinging giveaway winners: " + e.getMessage());
        }
    }

    // ─── Precise Scheduling ──────────────────────────────────────────

    /**
     * Schedules a single giveaway to end exactly at its end time.
     */
    public static void scheduleGiveaway(Giveaway giveaway, JDA jda) {
        long delayMs = giveaway.getEndTime().getTime() - System.currentTimeMillis();
        if (delayMs <= 0) {
            delayMs = 10_000; // schon abgelaufen (z.B. nach Neustart): kurz warten, bis alles bereit ist
        } else {
            System.out.println("Scheduling giveaway " + giveaway.getId() + " to end in " + (delayMs / 1000) + " seconds.");
        }
        final long giveawayId = giveaway.getId();
        Bot.schedulertasks.schedule(() -> {
            try {
                if (endzeitErreicht(giveawayId)) {
                    rollAndEndGiveaway(giveawayId, jda != null ? jda : Bot.getJda());
                }
            } catch (Exception e) {
                System.err.println("Error auto-ending giveaway " + giveawayId + ": " + e.getMessage());
            }
        }, delayMs, TimeUnit.MILLISECONDS);
    }

    /** Spielraum für Uhr-/Rundungsabweichungen zwischen Planer und Datenbank. */
    static final long ENDZEIT_TOLERANZ_MS = 2000;

    /**
     * Entscheidet für einen Timer, ob jetzt wirklich ausgelost wird. Die Endzeit kann per
     * {@code /giveaway setduration} nachträglich geändert worden sein, der Timer wurde aber auf
     * die alte geplant — darum frisch aus der Datenbank lesen. Liegt das Ende noch in der
     * Zukunft, bricht dieser Timer ab; der bei der Änderung neu geplante übernimmt.
     * Die kleine Toleranz verhindert, dass ein regulärer Timer wegen Rundung knapp zu früh
     * abbricht und das Giveaway nie endet.
     */
    static boolean endzeitErreicht(long giveawayId) {
        Giveaway aktuell = Giveaway.getById(giveawayId);
        if (aktuell == null || aktuell.isEnded()) return false;
        return endzeitErreicht(aktuell.getEndTime().getTime(), System.currentTimeMillis());
    }

    static boolean endzeitErreicht(long endeMs, long jetztMs) {
        return endeMs - jetztMs <= ENDZEIT_TOLERANZ_MS;
    }

    /**
     * Schedules all active giveaways. Called from Bot.java on startup.
     */
    public static void scheduleAllActiveGiveaways(JDA jda) {
        try {
            List<Giveaway> active = Giveaway.getAll(true);
            for (Giveaway g : active) {
                scheduleGiveaway(g, jda);
            }
        } catch (Exception e) {
            System.err.println("Error scheduling active giveaways: " + e.getMessage());
        }
    }
}
