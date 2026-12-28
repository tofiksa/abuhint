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
            val aiServiceClass = clazz.fieldValue("aiServiceClass", delegate) as Class<*>
            var builder = AiServices.builder(aiServiceClass)

            clazz.fieldValue("chatModel", delegate)?.let { builder = builder.chatModel(it as ChatModel) }
            clazz.fieldValue("streamingChatModel", delegate)?.let { builder = builder.streamingChatModel(it as StreamingChatModel) }
            clazz.fieldValue("chatMemory", delegate)?.let { builder = builder.chatMemory(it as ChatMemory) }
            clazz.fieldValue("chatMemoryProvider", delegate)?.let { builder = builder.chatMemoryProvider(it as ChatMemoryProvider) }
            clazz.fieldValue("contentRetriever", delegate)?.let { builder = builder.contentRetriever(it as ContentRetriever) }
            clazz.fieldValue("retrievalAugmentor", delegate)?.let { builder = builder.retrievalAugmentor(it as RetrievalAugmentor) }
            clazz.fieldValue("moderationModel", delegate)?.let { builder = builder.moderationModel(it as ModerationModel) }
            clazz.fieldValue("toolProvider", delegate)?.let { builder = builder.toolProvider(it as ToolProvider) }
            clazz.fieldValue("toolExecutionErrorHandler", delegate)?.let {
                builder = builder.toolExecutionErrorHandler(it as ToolExecutionErrorHandler)
            }
            clazz.fieldValue("toolArgumentsErrorHandler", delegate)?.let {
                builder = builder.toolArgumentsErrorHandler(it as ToolArgumentsErrorHandler)
            }

            @Suppress("UNCHECKED_CAST")
            val tools = clazz.fieldValue("tools", delegate) as List<Any>?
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

        private fun Class<*>.fieldValue(name: String, target: Any): Any? {
            val field = getDeclaredField(name)
            field.isAccessible = true
            return field.get(target)
        }
    }
}