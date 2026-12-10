package com.randompic.game

import com.randompic.model.GameMode
import com.randompic.model.NoConstraint

/**
 * This mode without its photo minimum (decision D1 asks each player for 50), for tests about
 * something else than importing: a game of a few photos is enough to check it.
 */
fun GameMode.withoutMinimum(): GameMode = copy(importConstraint = NoConstraint)
