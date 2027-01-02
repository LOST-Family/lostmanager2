package lostmanager.commands.coc.util.jsonutils;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import lostmanager.datawrapper.Player;
import lostmanager.datawrapper.User;
import lostmanager.dbutil.DBManager;
import lostmanager.dbutil.DBUtil;
import net.dv8tion.jda.api.interactions.commands.Command;

/**
 * Who may see whose uploaded JSON - the one rule behind /stats and /f2pcheck,
 * for the access check as well as for the autocomplete.
 *
 * - admins and {@link #UNRESTRICTED_USER_ID}: everyone
 * - leaders and co-leaders: the players of their own clans (clan as stored in
 *   {@code clan_members}); players without a LOST clan (applicants, former
 *   members, creators) stay with the admins on purpose
 * - everyone: their own linked accounts
 */
final class PlayerAccess {

	/** The one user who sees every upload without being an admin. */
	static final String UNRESTRICTED_USER_ID = "362260317071343630";

	private PlayerAccess() {
	}

	static boolean seesEveryone(User user) {
		return UNRESTRICTED_USER_ID.equals(user.getUserID()) || user.isAdmin();
	}

	static boolean canAccess(User user, String playerTag) {
		if (playerTag == null) {
			return false;
		}
		if (seesEveryone(user) || linkedTags(user).contains(playerTag)) {
			return true;
		}
		Set<String> ledClans = ledClans(user);
		return !ledClans.isEmpty() && DBUtil
				.getArrayListFromSQL("SELECT clan_tag FROM clan_members WHERE player_tag = ?", String.class, playerTag)
				.stream().anyMatch(ledClans::contains);
	}

	/** Autocomplete choices: exactly the uploads {@link #canAccess} allows. */
	static List<Command.Choice> choices(User user, String input) {
		if (seesEveryone(user)) {
			return UploadedPlayerChoices.forAll(input);
		}
		return UploadedPlayerChoices.forSome(input, filter(linkedTags(user), ledClans(user)));
	}

	/** Pure part: own accounts, or a player of a clan the user leads. */
	static Predicate<UploadedPlayerChoices.Entry> filter(Set<String> linkedTags, Set<String> ledClans) {
		return e -> linkedTags.contains(e.tag()) || (e.clanTag() != null && ledClans.contains(e.clanTag()));
	}

	private static Set<String> linkedTags(User user) {
		Set<String> tags = new HashSet<>();
		for (Player player : user.getAllLinkedAccounts()) {
			tags.add(player.getTag());
		}
		return tags;
	}

	private static Set<String> ledClans(User user) {
		Set<String> clans = new HashSet<>();
		for (String clantag : DBManager.getAllClans()) {
			if (user.isColeaderOrHigherInClan(clantag)) {
				clans.add(clantag);
			}
		}
		return clans;
	}
}
