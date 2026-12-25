package no.josefus.abuhint.secretary

object SecretaryChatIds {
    fun workerMemoryId(taskId: String): String = "worker-$taskId"

    fun familieWorkerMemoryId(taskId: String): String = "familie-worker-$taskId"
}
