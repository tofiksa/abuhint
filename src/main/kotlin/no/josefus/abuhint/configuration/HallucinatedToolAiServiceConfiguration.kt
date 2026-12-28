package no.josefus.abuhint.configuration

import dev.langchain4j.memory.ChatMemory
import dev.langchain4j.memory.chat.ChatMemoryProvider
import dev.langchain4j.model.chat.ChatModel
import dev.langchain4j.model.chat.StreamingChatModel
import dev.langchain4j.model.moderation.ModerationModel
import dev.langchain4j.rag.RetrievalAugmentor
import dev.langchain4j.rag.content.retriever.ContentRetriever
import dev.langchain4j.service.AiServices
import dev.langchain4j.service.tool.ToolArgumentsErrorHandler
import dev.langchain4j.service.tool.ToolExecutionErrorHandler
import dev.langchain4j.service.tool.ToolProvider
import org.springframework.aop.support.AopUtils
import org.springframework.beans.factory.config.BeanPostProcessor
import org.springframework.beans.factory.FactoryBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.lang.reflect.Method

/**
 * LangChain4j Spring registers package-private [dev.langchain4j.service.spring.AiServiceFactory] beans.
 * Wrap them so every AiService gets [HallucinatedToolRecovery] instead of failing the whole chat turn.
 */
@Configuration
class HallucinatedToolAiServiceConfiguration {

    @Bean
    fun hallucinatedToolAiServiceFactoryPostProcessor(
        recovery: HallucinatedToolRecovery,
    ): BeanPostProcessor = object : BeanPostProcessor {
        override fun postProcessAfterInitialization(bean: Any, beanName: String): Any =
            if (bean.javaClass.name == "dev.langchain4j.service.spring.AiServiceFactory") {
                HallucinationSafeAiServiceFactory(bean, recovery)
            } else {
                bean
            }
    }

    private class HallucinationSafeAiServiceFactory(
        private val delegate: Any,
        private val recovery: HallucinatedToolRecovery,
    ) : FactoryBean<Any> {

        override fun getObject(): Any = buildWithRecovery()

        override fun getObjectType(): Class<*> =
            (delegate as FactoryBean<*>).objectType
                ?: error("AiServiceFactory missing objectType on $delegate")

        override fun isSingleton(): Boolean = true

        private fun buildWithRecovery(): Any {
            val clazz = delegate.javaClass
            val aiServiceClass = clazz.getField("aiServiceClass").get(delegate) as Class<*>
            var builder = AiServices.builder(aiServiceClass)

            clazz.getField("chatModel").get(delegate)?.let { builder = builder.chatModel(it as ChatModel) }
            clazz.getField("streamingChatModel").get(delegate)?.let { builder = builder.streamingChatModel(it as StreamingChatModel) }
            clazz.getField("chatMemory").get(delegate)?.let { builder = builder.chatMemory(it as ChatMemory) }
            clazz.getField("chatMemoryProvider").get(delegate)?.let { builder = builder.chatMemoryProvider(it as ChatMemoryProvider) }
            clazz.getField("contentRetriever").get(delegate)?.let { builder = builder.contentRetriever(it as ContentRetriever) }
            clazz.getField("retrievalAugmentor").get(delegate)?.let { builder = builder.retrievalAugmentor(it as RetrievalAugmentor) }
            clazz.getField("moderationModel").get(delegate)?.let { builder = builder.moderationModel(it as ModerationModel) }
            clazz.getField("toolProvider").get(delegate)?.let { builder = builder.toolProvider(it as ToolProvider) }
            clazz.getField("toolExecutionErrorHandler").get(delegate)?.let {
                builder = builder.toolExecutionErrorHandler(it as ToolExecutionErrorHandler)
            }
            clazz.getField("toolArgumentsErrorHandler").get(delegate)?.let {
                builder = builder.toolArgumentsErrorHandler(it as ToolArgumentsErrorHandler)
            }

            @Suppress("UNCHECKED_CAST")
            val tools = clazz.getField("tools").get(delegate) as List<Any>?
            val aopEnhancedTools: Method? = clazz.declaredMethods.firstOrNull { it.name == "aopEnhancedTools" }
            if (aopEnhancedTools != null) {
                aopEnhancedTools.isAccessible = true
            }
            tools?.forEach { tool ->
                builder = if (AopUtils.isAopProxy(tool) && aopEnhancedTools != null) {
                    @Suppress("UNCHECKED_CAST")
                    val map = aopEnhancedTools.invoke(delegate, tool) as Map<*, *>
                    builder.tools(map as Map<Any, Any>)
                } else {
                    builder.tools(tool)
                }
            }

            return builder
                .hallucinatedToolNameStrategy(recovery::recover)
                .build()
        }
    }
}