package com.shinku.reader.presentation.more.stats

import androidx.compose.runtime.Composable
import com.shinku.reader.domain.history.model.Badge
import com.shinku.reader.i18n.MR
import com.shinku.reader.presentation.core.i18n.stringResource
import dev.icerock.moko.resources.StringResource

private data class BadgeCopy(
    val name: StringResource,
    val description: StringResource,
    val hint: StringResource,
)

private val badgeCopyById = mapOf(
    "time_1" to BadgeCopy(MR.strings.shinku_badge_time_1_name, MR.strings.shinku_badge_time_1_desc, MR.strings.shinku_badge_time_1_hint),
    "time_10" to BadgeCopy(MR.strings.shinku_badge_time_10_name, MR.strings.shinku_badge_time_10_desc, MR.strings.shinku_badge_time_10_hint),
    "time_50" to BadgeCopy(MR.strings.shinku_badge_time_50_name, MR.strings.shinku_badge_time_50_desc, MR.strings.shinku_badge_time_50_hint),
    "time_100" to BadgeCopy(MR.strings.shinku_badge_time_100_name, MR.strings.shinku_badge_time_100_desc, MR.strings.shinku_badge_time_100_hint),
    "time_250" to BadgeCopy(MR.strings.shinku_badge_time_250_name, MR.strings.shinku_badge_time_250_desc, MR.strings.shinku_badge_time_250_hint),
    "time_500" to BadgeCopy(MR.strings.shinku_badge_time_500_name, MR.strings.shinku_badge_time_500_desc, MR.strings.shinku_badge_time_500_hint),
    "time_1000" to BadgeCopy(MR.strings.shinku_badge_time_1000_name, MR.strings.shinku_badge_time_1000_desc, MR.strings.shinku_badge_time_1000_hint),
    "time_2500" to BadgeCopy(MR.strings.shinku_badge_time_2500_name, MR.strings.shinku_badge_time_2500_desc, MR.strings.shinku_badge_time_2500_hint),
    "chap_25" to BadgeCopy(MR.strings.shinku_badge_chap_25_name, MR.strings.shinku_badge_chap_25_desc, MR.strings.shinku_badge_chap_25_hint),
    "centurion" to BadgeCopy(MR.strings.shinku_badge_centurion_name, MR.strings.shinku_badge_centurion_desc, MR.strings.shinku_badge_centurion_hint),
    "chap_250" to BadgeCopy(MR.strings.shinku_badge_chap_250_name, MR.strings.shinku_badge_chap_250_desc, MR.strings.shinku_badge_chap_250_hint),
    "chap_500" to BadgeCopy(MR.strings.shinku_badge_chap_500_name, MR.strings.shinku_badge_chap_500_desc, MR.strings.shinku_badge_chap_500_hint),
    "chap_1000" to BadgeCopy(MR.strings.shinku_badge_chap_1000_name, MR.strings.shinku_badge_chap_1000_desc, MR.strings.shinku_badge_chap_1000_hint),
    "chap_2500" to BadgeCopy(MR.strings.shinku_badge_chap_2500_name, MR.strings.shinku_badge_chap_2500_desc, MR.strings.shinku_badge_chap_2500_hint),
    "chap_5000" to BadgeCopy(MR.strings.shinku_badge_chap_5000_name, MR.strings.shinku_badge_chap_5000_desc, MR.strings.shinku_badge_chap_5000_hint),
    "chap_10000" to BadgeCopy(MR.strings.shinku_badge_chap_10000_name, MR.strings.shinku_badge_chap_10000_desc, MR.strings.shinku_badge_chap_10000_hint),
    "streak_3" to BadgeCopy(MR.strings.shinku_badge_streak_3_name, MR.strings.shinku_badge_streak_3_desc, MR.strings.shinku_badge_streak_3_hint),
    "streak_7" to BadgeCopy(MR.strings.shinku_badge_streak_7_name, MR.strings.shinku_badge_streak_7_desc, MR.strings.shinku_badge_streak_7_hint),
    "streak_14" to BadgeCopy(MR.strings.shinku_badge_streak_14_name, MR.strings.shinku_badge_streak_14_desc, MR.strings.shinku_badge_streak_14_hint),
    "streak_30" to BadgeCopy(MR.strings.shinku_badge_streak_30_name, MR.strings.shinku_badge_streak_30_desc, MR.strings.shinku_badge_streak_30_hint),
    "streak_60" to BadgeCopy(MR.strings.shinku_badge_streak_60_name, MR.strings.shinku_badge_streak_60_desc, MR.strings.shinku_badge_streak_60_hint),
    "streak_100" to BadgeCopy(MR.strings.shinku_badge_streak_100_name, MR.strings.shinku_badge_streak_100_desc, MR.strings.shinku_badge_streak_100_hint),
    "streak_180" to BadgeCopy(MR.strings.shinku_badge_streak_180_name, MR.strings.shinku_badge_streak_180_desc, MR.strings.shinku_badge_streak_180_hint),
    "streak_365" to BadgeCopy(MR.strings.shinku_badge_streak_365_name, MR.strings.shinku_badge_streak_365_desc, MR.strings.shinku_badge_streak_365_hint),
    "lib_10" to BadgeCopy(MR.strings.shinku_badge_lib_10_name, MR.strings.shinku_badge_lib_10_desc, MR.strings.shinku_badge_lib_10_hint),
    "lib_50" to BadgeCopy(MR.strings.shinku_badge_lib_50_name, MR.strings.shinku_badge_lib_50_desc, MR.strings.shinku_badge_lib_50_hint),
    "lib_100" to BadgeCopy(MR.strings.shinku_badge_lib_100_name, MR.strings.shinku_badge_lib_100_desc, MR.strings.shinku_badge_lib_100_hint),
    "lib_250" to BadgeCopy(MR.strings.shinku_badge_lib_250_name, MR.strings.shinku_badge_lib_250_desc, MR.strings.shinku_badge_lib_250_hint),
    "lib_500" to BadgeCopy(MR.strings.shinku_badge_lib_500_name, MR.strings.shinku_badge_lib_500_desc, MR.strings.shinku_badge_lib_500_hint),
    "comp_1" to BadgeCopy(MR.strings.shinku_badge_comp_1_name, MR.strings.shinku_badge_comp_1_desc, MR.strings.shinku_badge_comp_1_hint),
    "comp_5" to BadgeCopy(MR.strings.shinku_badge_comp_5_name, MR.strings.shinku_badge_comp_5_desc, MR.strings.shinku_badge_comp_5_hint),
    "comp_25" to BadgeCopy(MR.strings.shinku_badge_comp_25_name, MR.strings.shinku_badge_comp_25_desc, MR.strings.shinku_badge_comp_25_hint),
    "comp_50" to BadgeCopy(MR.strings.shinku_badge_comp_50_name, MR.strings.shinku_badge_comp_50_desc, MR.strings.shinku_badge_comp_50_hint),
    "genre_5" to BadgeCopy(MR.strings.shinku_badge_genre_5_name, MR.strings.shinku_badge_genre_5_desc, MR.strings.shinku_badge_genre_5_hint),
    "genre_15" to BadgeCopy(MR.strings.shinku_badge_genre_15_name, MR.strings.shinku_badge_genre_15_desc, MR.strings.shinku_badge_genre_15_hint),
    "genre_20" to BadgeCopy(MR.strings.shinku_badge_genre_20_name, MR.strings.shinku_badge_genre_20_desc, MR.strings.shinku_badge_genre_20_hint),
    "genre_35" to BadgeCopy(MR.strings.shinku_badge_genre_35_name, MR.strings.shinku_badge_genre_35_desc, MR.strings.shinku_badge_genre_35_hint),
    "genre_action" to BadgeCopy(MR.strings.shinku_badge_genre_action_name, MR.strings.shinku_badge_genre_action_desc, MR.strings.shinku_badge_genre_action_hint),
    "genre_romance" to BadgeCopy(MR.strings.shinku_badge_genre_romance_name, MR.strings.shinku_badge_genre_romance_desc, MR.strings.shinku_badge_genre_romance_hint),
    "genre_fantasy" to BadgeCopy(MR.strings.shinku_badge_genre_fantasy_name, MR.strings.shinku_badge_genre_fantasy_desc, MR.strings.shinku_badge_genre_fantasy_hint),
    "genre_sol" to BadgeCopy(MR.strings.shinku_badge_genre_sol_name, MR.strings.shinku_badge_genre_sol_desc, MR.strings.shinku_badge_genre_sol_hint),
    "night_owl" to BadgeCopy(MR.strings.shinku_badge_night_owl_name, MR.strings.shinku_badge_night_owl_desc, MR.strings.shinku_badge_night_owl_hint),
    "night_owl_25" to BadgeCopy(MR.strings.shinku_badge_night_owl_25_name, MR.strings.shinku_badge_night_owl_25_desc, MR.strings.shinku_badge_night_owl_25_hint),
    "early_bird" to BadgeCopy(MR.strings.shinku_badge_early_bird_name, MR.strings.shinku_badge_early_bird_desc, MR.strings.shinku_badge_early_bird_hint),
    "early_bird_25" to BadgeCopy(MR.strings.shinku_badge_early_bird_25_name, MR.strings.shinku_badge_early_bird_25_desc, MR.strings.shinku_badge_early_bird_25_hint),
    "lunch_reader" to BadgeCopy(MR.strings.shinku_badge_lunch_reader_name, MR.strings.shinku_badge_lunch_reader_desc, MR.strings.shinku_badge_lunch_reader_hint),
    "marathoner" to BadgeCopy(MR.strings.shinku_badge_marathoner_name, MR.strings.shinku_badge_marathoner_desc, MR.strings.shinku_badge_marathoner_hint),
    "marathon_6" to BadgeCopy(MR.strings.shinku_badge_marathon_6_name, MR.strings.shinku_badge_marathon_6_desc, MR.strings.shinku_badge_marathon_6_hint),
    "weekend_war" to BadgeCopy(MR.strings.shinku_badge_weekend_war_name, MR.strings.shinku_badge_weekend_war_desc, MR.strings.shinku_badge_weekend_war_hint),
    "speed_demon" to BadgeCopy(MR.strings.shinku_badge_speed_demon_name, MR.strings.shinku_badge_speed_demon_desc, MR.strings.shinku_badge_speed_demon_hint),
    "speed_40" to BadgeCopy(MR.strings.shinku_badge_speed_40_name, MR.strings.shinku_badge_speed_40_desc, MR.strings.shinku_badge_speed_40_hint),
    "tracker_1" to BadgeCopy(MR.strings.shinku_badge_tracker_1_name, MR.strings.shinku_badge_tracker_1_desc, MR.strings.shinku_badge_tracker_1_hint),
    "tracker_50" to BadgeCopy(MR.strings.shinku_badge_tracker_50_name, MR.strings.shinku_badge_tracker_50_desc, MR.strings.shinku_badge_tracker_50_hint),
    "tracker_100" to BadgeCopy(MR.strings.shinku_badge_tracker_100_name, MR.strings.shinku_badge_tracker_100_desc, MR.strings.shinku_badge_tracker_100_hint),
)

private val badgeIdByEnglishName = mapOf(
    "First Page Turned" to "time_1",
    "Novice Reader" to "time_10",
    "Avid Reader" to "time_50",
    "Dedicated Reader" to "time_100",
    "Seasoned Reader" to "time_250",
    "Master Reader" to "time_500",
    "Sage Reader" to "time_1000",
    "Living Library" to "time_2500",
    "Chapter Initiate" to "chap_25",
    "Centurion" to "centurion",
    "Volume Devourer" to "chap_250",
    "Legionnaire" to "chap_500",
    "Millennium Club" to "chap_1000",
    "Grand Chronicler" to "chap_2500",
    "Archivist Supreme" to "chap_5000",
    "Transcendent" to "chap_10000",
    "Ignition" to "streak_3",
    "Weekly Warrior" to "streak_7",
    "Fortnight Flame" to "streak_14",
    "Monthly Master" to "streak_30",
    "Bimonthly Titan" to "streak_60",
    "Centennial Streak" to "streak_100",
    "Half-Year Habit" to "streak_180",
    "Year of the Reader" to "streak_365",
    "Personal Shelf" to "lib_10",
    "Bookcase Builder" to "lib_50",
    "Bibliophile" to "lib_100",
    "Sanctuary Keeper" to "lib_250",
    "Grand Curator" to "lib_500",
    "First Finale" to "comp_1",
    "Series Finisher" to "comp_5",
    "Storyline Connoisseur" to "comp_25",
    "Master of Endings" to "comp_50",
    "Genre Explorer" to "genre_5",
    "Genre Adventurer" to "genre_15",
    "Genre Polymath" to "genre_20",
    "Omnivore" to "genre_35",
    "Shounen Spirit" to "genre_action",
    "Heartstrings" to "genre_romance",
    "Isekai Wanderer" to "genre_fantasy",
    "Cozy Corner" to "genre_sol",
    "Night Owl" to "night_owl",
    "Creature of the Night" to "night_owl_25",
    "Early Bird" to "early_bird",
    "Dawn Patrol" to "early_bird_25",
    "Lunchtime Escape" to "lunch_reader",
    "Manga Marathoner" to "marathoner",
    "All-Day Binge" to "marathon_6",
    "Weekend Warrior" to "weekend_war",
    "Speed Demon" to "speed_demon",
    "Lightning Reader" to "speed_40",
    "Tracker Linked" to "tracker_1",
    "Synced Scholar" to "tracker_50",
    "Master of Records" to "tracker_100",
)

@Composable
internal fun badgeDisplayName(badge: Badge): String {
    val copy = badgeCopyById[badge.id] ?: return badge.name
    return stringResource(copy.name)
}

@Composable
internal fun badgeDisplayName(badgeName: String): String {
    val id = badgeIdByEnglishName[badgeName] ?: return badgeName
    val copy = badgeCopyById[id] ?: return badgeName
    return stringResource(copy.name)
}

@Composable
internal fun badgeDisplayDescription(badge: Badge): String {
    val copy = badgeCopyById[badge.id] ?: return badge.description
    return stringResource(copy.description)
}

@Composable
internal fun badgeDisplayHint(badge: Badge): String {
    val copy = badgeCopyById[badge.id] ?: return badge.hint
    return stringResource(copy.hint)
}

@Composable
internal fun badgeDisplayProgress(badge: Badge): String {
    val hours = stringResource(MR.strings.shinku_badge_unit_hours)
    val days = stringResource(MR.strings.shinku_badge_unit_days)
    val pagesPerMin = stringResource(MR.strings.shinku_badge_unit_pages_per_min)
    return badge.progressText
        .replace(" p/m", " $pagesPerMin")
        .replace(" days", " $days")
        .replace("h", hours)
}
