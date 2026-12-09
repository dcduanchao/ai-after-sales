package com.dc.aftersales.config;

import org.springframework.ai.chat.client.advisor.api.Advisor;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.session.SessionService;
import org.springframework.ai.session.advisor.SessionAdvisors;
import org.springframework.ai.session.compaction.*;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

@Configuration
public class ChatMemoryConfig {



    //新版session记忆 本地内存 后面走msql
//    @Bean
//    public SessionService sessionService() {
//        return DefaultSessionService.builder()
//                .sessionRepository(
//                        InMemorySessionRepository.builder().build()
//                )
//                .build();
//    }


    //    Event 和 Turn 的区别
//- Event（事件）：一条用户消息、一条 AI 回复、一条工具调用结果等。
//            - Turn（轮次）：从用户发起请求开始，到 AI 完成回复的一整轮交互，可以包含多个 Event。
    @Bean
    public List<Advisor> sessionAdvisors(SessionService service, ChatModel chatModel) {
        return SessionAdvisors.builder(service)
                .compaction(
                        //保存
                        CompositeCompactionTrigger.anyOf(
                                new TurnCountTrigger(20),

                                TokenCountTrigger.builder()
                                        .threshold(8000)
                                        .build()
                        ),
                        //压缩
                        WindowCompactionStrategy.builder()
                                .lastTurns(2)
                                .summarizer(ChatModelSummarizer.builder(chatModel)
                                        .overlapSize(2)//压缩重叠消息数
                                        .build()
                                )
                                .build()


                ) .asyncCompaction(true) //异步摘要
                .build();
    }

//    @Bean
//    public CompactionStrategy compactionStrategy(ChatModel chatModel) {
//
//        return WindowCompactionStrategy.builder()
//                // 保留最近10轮完整对话
//                .lastTurns(10)
//
//                .summarizer(ChatModelSummarizer.builder(chatModel)
//
//                        // 摘要模型参数
//                        .chatOptions(ChatOptions.builder()
//                                .model("gpt-4.1-mini")
//                                .temperature(0.1)
//                                .maxTokens(2048)
//                                .build())
//
//                        // 保留事件的重叠数量
//                        .overlapSize(2)
//
//                        // 摘要生成规则
//                        .systemPrompt("""
//                            你是一个专业的会话记忆压缩助手。
//
//                            请结合之前的摘要和历史对话，
//                            生成一份简洁、准确的滚动摘要。
//
//                            必须保留：
//                            1. 用户的核心需求和目标。
//                            2. 用户明确表达的偏好。
//                            3. 重要事实和技术参数。
//                            4. 已经完成的任务。
//                            5. 尚未解决的问题。
//                            6. 关键决策及其原因。
//                            7. 重要的代码、类名和配置项。
//
//                            不要添加原始对话中不存在的信息。
//                            删除重复、无关和已经失效的信息。
//                            使用中文输出结构化摘要。
//                            """)
//
//                        // 摘要轮次的用户消息
//                        .shadowPrompt("请总结此前的会话内容。")
//
//                        // 使用框架默认的事件格式化方式
//                        .eventFormatter(EventText::of)
//
//                        // 摘要失败回调
//                        .onSummarizationFailure(request -> {
//                            System.err.println("会话摘要压缩失败");
//                        })
//
//                        .build())
//
//                .build();
//    }

//TurnCountTrigger(1)：超过一轮才触发压缩。
//lastTurns(1)：保留最近一轮完整对话。
//lastEvents(1)：按事件数量计算，但正式版会保护最新完整对话，不会强行截断一轮对话。
//压缩不会删除底层存储的历史记录，只会缩小有效上下文。
//正式版是在本次模型调用结束后进行压缩






}
