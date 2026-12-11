package lostmanager.util;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.channel.concrete.ThreadChannel;
import net.dv8tion.jda.api.entities.channel.middleman.GuildChannel;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import net.dv8tion.jda.api.entities.channel.unions.MessageChannelUnion;
import net.dv8tion.jda.api.events.message.MessageReceivedEvent;
import net.dv8tion.jda.api.exceptions.ErrorHandler;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.requests.ErrorResponse;
import net.dv8tion.jda.api.utils.TimeUtil;

/**
 * Honeypot against phished accounts.
 *
 * A hijacked account posts its advertisement into every channel it can reach,
 * so one channel nobody has a reason to write in is enough to recognise it: any
 * message in the trap channel is treated as proof that the account is no longer
 * under the owner's control.
 *
 * The reaction is deliberately mild for the player and hard for the spam - the
 * account is muted for an hour (long enough for the owner to notice and for
 * staff to react, short enough to not punish the victim) and everything it
 * wrote in the last 30 minutes is deleted server-wide.
 */
public class PhishTrap extends ListenerAdapter {

	private static final String TRAP_CHANNEL_ID = resolveTrapChannelId();

	/** How long the account is muted after it walked into the trap. */
	public static final Duration TIMEOUT_DURATION = Duration.ofHours(1);

	/** How far back the message sweep reaches. */
	public static final Duration DELETE_WINDOW = Duration.ofMinutes(30);

	private static final String TRAP_LOG_PREFIX = "Phishing trap";
	private static final String TRAP_TIMEOUT_REASON = "Phishing-Schutz: Nachricht im Trap-Channel";

	/**
	 * Upper bound of messages read per channel. A channel that saw more than this
	 * within the delete window is busier than any human spammer can outrun, and the
	 * cap keeps a single trigger from paging through a whole channel history.
	 */
	private static final int HISTORY_SCAN_LIMIT = 500;

	/**
	 * A spammer usually fires several messages before the mute lands, and every one
	 * of them would start its own server-wide sweep. Within this window only the
	 * first message sweeps; the later ones are simply deleted.
	 */
	private static final long RESWEEP_COOLDOWN_MILLIS = 60_000;

	private static final Map<Long, Long> lastTriggered = new ConcurrentHashMap<>();

	private static String resolveTrapChannelId() {
		String fromEnv = System.getenv("PHISH_TRAP_CHANNEL_ID");
		return (fromEnv != null && !fromEnv.isEmpty()) ? fromEnv : "1543271724051595396";
	}

	@SuppressWarnings("null")
	@Override
	public void onMessageReceived(MessageReceivedEvent event) {
		if (!event.isFromGuild() || !isTrapChannel(event.getChannel())) {
			return;
		}

		if (event.getAuthor().isBot() || event.getAuthor().isSystem() || event.isWebhookMessage()) {
			return;
		}

		long userId = event.getAuthor().getIdLong();
		if (!claimTrigger(userId)) {
			event.getMessage().delete().queue(null, new ErrorHandler().ignore(ErrorResponse.UNKNOWN_MESSAGE));
			return;
		}

		Guild guild = event.getGuild();
		System.out.println("Phishing trap triggered by " + event.getAuthor().getName() + " (" + userId + ")");

		Member member = event.getMember();
		if (member != null) {
			timeout(member, TRAP_TIMEOUT_REASON, TRAP_LOG_PREFIX);
		} else {
			guild.retrieveMemberById(userId).queue(m -> timeout(m, TRAP_TIMEOUT_REASON, TRAP_LOG_PREFIX),
					_ -> System.err.println("Phishing trap: member " + userId + " could not be retrieved for timeout"));
		}

		purgeRecentMessages(guild, userId, TRAP_LOG_PREFIX);
	}

	/**
	 * Threads count as part of the trap - otherwise a thread underneath the trap
	 * channel would be a free spot to post in.
	 */
	private boolean isTrapChannel(MessageChannelUnion channel) {
		if (channel.getId().equals(TRAP_CHANNEL_ID)) {
			return true;
		}

		if (channel instanceof ThreadChannel thread) {
			return thread.getParentChannel().getId().equals(TRAP_CHANNEL_ID);
		}

		return false;
	}

	/**
	 * @return true if this message is the one that owns the sweep, false if the
	 *         same account already triggered one moments ago.
	 */
	private boolean claimTrigger(long userId) {
		long now = System.currentTimeMillis();
		lastTriggered.entrySet().removeIf(entry -> now - entry.getValue() > RESWEEP_COOLDOWN_MILLIS);
		return lastTriggered.putIfAbsent(userId, now) == null;
	}

	/**
	 * Mutes the member for {@link #TIMEOUT_DURATION}. Shared with the /spam command,
	 * which triggers the same reaction by hand.
	 *
	 * @param reason    audit log reason (at most 512 characters, cut otherwise)
	 * @param logPrefix start of every journal line, e.g. "Phishing trap"
	 * @return completes with true once the mute is in place, false if it was not
	 *         possible (missing permission, member outranks the bot, request failed);
	 *         never completes exceptionally
	 */
	@SuppressWarnings("null")
	public static CompletableFuture<Boolean> timeout(Member member, String reason, String logPrefix) {
		Member self = member.getGuild().getSelfMember();
		String name = member.getUser().getName();

		if (!self.hasPermission(Permission.MODERATE_MEMBERS)) {
			System.err.println(logPrefix + ": missing MODERATE_MEMBERS permission, " + name + " was not muted");
			return CompletableFuture.completedFuture(false);
		}

		// Members above the bot and administrators cannot be muted at all; their
		// messages are still deleted below.
		if (!self.canInteract(member)) {
			System.err.println(logPrefix + ": " + name + " outranks the bot and was not muted");
			return CompletableFuture.completedFuture(false);
		}

		String auditReason = reason.length() > 512 ? reason.substring(0, 512) : reason;
		CompletableFuture<Boolean> result = new CompletableFuture<>();
		member.timeoutFor(TIMEOUT_DURATION).reason(auditReason).queue(_ -> {
			System.out.println(logPrefix + ": muted " + name + " for " + TIMEOUT_DURATION.toHours() + "h");
			result.complete(true);
		}, error -> {
			System.err.println(logPrefix + ": muting " + name + " failed - " + error.getMessage());
			result.complete(false);
		});
		return result;
	}

	/** Outcome of a sweep, for the /spam reply. */
	public record SweepResult(int deleted, int failed, int unreachableChannels) {
	}

	/**
	 * Deletes everything the account wrote server-wide within the delete window.
	 * Each channel is read in parallel so the spam disappears in one go instead of
	 * channel by channel.
	 */
	@SuppressWarnings("null")
	public static CompletableFuture<SweepResult> purgeRecentMessages(Guild guild, long userId, String logPrefix) {
		OffsetDateTime cutoff = OffsetDateTime.now().minus(DELETE_WINDOW);
		long cutoffSnowflake = TimeUtil.getDiscordTimestamp(System.currentTimeMillis() - DELETE_WINDOW.toMillis());
		Member self = guild.getSelfMember();
		AtomicInteger deleted = new AtomicInteger();
		AtomicInteger failed = new AtomicInteger();
		List<CompletableFuture<Void>> sweeps = new ArrayList<>();
		int unreachable = 0;

		for (GuildMessageChannel channel : collectMessageChannels(guild)) {
			if (!self.hasPermission(channel, Permission.VIEW_CHANNEL, Permission.MESSAGE_HISTORY,
					Permission.MESSAGE_MANAGE)) {
				unreachable++;
				continue;
			}

			// The newest message id is known from the gateway, so channels that went
			// quiet before the window opened are skipped without a single request.
			long latestMessageId = channel.getLatestMessageIdLong();
			if (latestMessageId != 0 && latestMessageId < cutoffSnowflake) {
				continue;
			}

			sweeps.add(channel.getIterableHistory()
					.takeUntilAsync(HISTORY_SCAN_LIMIT, message -> message.getTimeCreated().isBefore(cutoff))
					.thenCompose(history -> {
						List<Message> spam = history.stream()
								.filter(message -> message.getAuthor().getIdLong() == userId).toList();
						if (spam.isEmpty()) {
							return CompletableFuture.<Void>completedFuture(null);
						}

						// Wait for the deletes themselves, so the count only holds what is gone.
						return CompletableFuture.allOf(channel.purgeMessages(spam).toArray(CompletableFuture[]::new))
								.handle((_, error) -> {
									if (error == null) {
										deleted.addAndGet(spam.size());
									} else {
										failed.addAndGet(spam.size());
										System.err.println(logPrefix + ": deleting in #" + channel.getName()
												+ " failed - " + error.getMessage());
									}
									return null;
								});
					}).exceptionally(error -> {
						System.err.println(logPrefix + ": reading #" + channel.getName() + " failed - "
								+ error.getMessage());
						return null;
					}));
		}

		// Channels the bot may not clean are worth naming: without them the sweep
		// silently leaves spam behind.
		int unreachableChannels = unreachable;
		String skipped = unreachable == 0 ? ""
				: " (" + unreachable + " channel(s) skipped, missing view/history/manage permission)";

		return CompletableFuture.allOf(sweeps.toArray(CompletableFuture[]::new)).handle((_, _) -> {
			System.out.println(logPrefix + ": deleted " + deleted.get() + " message(s) of " + userId
					+ " from the last " + DELETE_WINDOW.toMinutes() + " minutes" + skipped
					+ (failed.get() > 0 ? " (" + failed.get() + " could not be deleted)" : ""));
			return new SweepResult(deleted.get(), failed.get(), unreachableChannels);
		});
	}

	/**
	 * Every channel of the guild that can hold messages, threads included. Archived
	 * threads are not cached and therefore out of reach, but nothing is archived
	 * within half an hour of the last message in it.
	 */
	private static List<GuildMessageChannel> collectMessageChannels(Guild guild) {
		Map<Long, GuildMessageChannel> channels = new LinkedHashMap<>();

		for (GuildChannel channel : guild.getChannels()) {
			if (channel instanceof GuildMessageChannel messageChannel) {
				channels.putIfAbsent(messageChannel.getIdLong(), messageChannel);
			}
		}

		for (ThreadChannel thread : guild.getThreadChannelCache()) {
			channels.putIfAbsent(thread.getIdLong(), thread);
		}

		return new ArrayList<>(channels.values());
	}
}
