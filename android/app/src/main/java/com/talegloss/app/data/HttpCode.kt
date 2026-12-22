package com.talegloss.app.data

import retrofit2.HttpException

/** The server's status code behind this failure, or null when it never answered. */
val UserFacingException.httpCode: Int? get() = (cause as? HttpException)?.code()

/** A server from before this feature. The app hides what it can't do. */
val UserFacingException.notOnThisServer: Boolean get() = httpCode == 404 || httpCode == 405
