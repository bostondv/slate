package com.slate.tv.data

import com.slate.tv.domain.ProfileModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull

/*
 * Who sees which downloads, recordings and schedules. The repositories apply it to everything they hand to
 * screens; the queue, the recorder, limits and cleanup work on every row.
 */

/** A Kids profile has only its own rows, every other profile has them all. */
fun ProfileModel.sees(ownerProfileId: Long?): Boolean = !isKids || ownerProfileId == id

/** The rows the active profile sees, again on every switch. Nothing until the profile is known. */
fun <T> Flow<List<T>>.visibleTo(profile: Flow<ProfileModel?>, owner: (T) -> Long?): Flow<List<T>> =
    combine(this, profile.filterNotNull()) { rows, active -> rows.filter { active.sees(owner(it)) } }
