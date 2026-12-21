package studio.custody.events;

import java.time.Clock;
import java.util.concurrent.TimeUnit;

import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.core.MessageListener;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name="custody.bridge.enabled",havingValue="true")
class EventBridgeConfiguration {
    @Bean
    @DependsOnDatabaseInitialization
    EventBridge eventBridge(JdbcTemplate db, PlatformTransactionManager transactions,
                            @Value("${custody.bridge.domains}") String domains,
                            @Value("${custody.bridge.topic:}") String topic,
                            @Value("${custody.bridge.isolated:true}") boolean isolated) {
        return new EventBridge(db,transactions,Clock.systemUTC(),domains,topic,isolated);
    }

    @Bean
    SimpleMessageListenerContainer vaultInput(ConnectionFactory rabbit, EventBridge bridge,
                                               @Value("${custody.bridge.queue}") String queue) {
        if (queue.isBlank()) throw new IllegalArgumentException("Missing Vault queue");
        var container=new SimpleMessageListenerContainer(rabbit);
        container.setQueueNames(queue);
        container.setMissingQueuesFatal(true);
        container.setConcurrentConsumers(1);
        container.setPrefetchCount(1);
        container.setAcknowledgeMode(AcknowledgeMode.AUTO);
        container.setDefaultRequeueRejected(true);
        // AUTO acknowledges after successful return. TransactionTemplate commits before return.
        // Raw MessageListener bypasses any content-type based message converters.
        container.setMessageListener((MessageListener) message -> bridge.ingest(message.getBody()));
        return container;
    }

    @Bean
    Relay vaultRelay(EventBridge bridge, KafkaTemplate<String,byte[]> kafka) {
        return new Relay(bridge,kafka);
    }

    static final class Relay {
        private final EventBridge bridge;
        private final KafkaTemplate<String,byte[]> kafka;

        Relay(EventBridge bridge, KafkaTemplate<String,byte[]> kafka) {
            this.bridge=bridge;
            this.kafka=kafka;
        }

        @Scheduled(fixedDelayString="${custody.bridge.poll-ms:500}")
        public void publish() {
            for (int i=0; i<50 && !Thread.currentThread().isInterrupted(); i++) {
                if (bridge.publish((topic,key,raw) ->
                        kafka.send(topic,key,raw).get(10,TimeUnit.SECONDS))==0) break;
            }
        }
    }
}
