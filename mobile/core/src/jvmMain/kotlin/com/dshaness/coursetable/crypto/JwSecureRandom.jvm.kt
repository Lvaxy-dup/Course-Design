package com.dshaness.coursetable.crypto

import java.security.SecureRandom

private val random = SecureRandom()

actual fun jwSecureRandomBytes(count: Int): ByteArray = ByteArray(count).also { random.nextBytes(it) }
