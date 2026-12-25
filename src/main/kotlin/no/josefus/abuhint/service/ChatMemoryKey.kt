package no.josefus.abuhint.service

/**
 * Minnet må tilhøre innlogget bruker, fordi klienten kan sende hvilken som helst [chatId].
 *
 * Klientene bruker brukernavnet som chatId. Den nøkkelen er uendret, slik at eksisterende minne beholdes.
 * Lengden foran [userId] gjør nøkkelen entydig også når brukernavnet inneholder kolon.
 */
fun chatMemoryKey(userId: String, chatId: String): String =
    if (chatId == userId && ':' !in userId) userId else "${userId.length}:$userId:$chatId"
