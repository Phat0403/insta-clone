package dev.instaclone.api;

import java.util.concurrent.atomic.AtomicLong;
import javax.sql.DataSource;
import net.ttddyy.dsproxy.listener.QueryExecutionListener;
import net.ttddyy.dsproxy.support.ProxyDataSourceBuilder;
import net.ttddyy.dsproxy.ExecutionInfo;
import net.ttddyy.dsproxy.QueryInfo;
import java.util.List;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Counts every SQL statement the application executes, across all threads, so a test can assert
 * that an endpoint runs a constant number of queries per request (no N+1). Import it with
 * {@code @Import(SqlStatementCounter.Config.class)}; that test class then gets its own context.
 * Not itself a {@link QueryExecutionListener} bean: the JDBC tracing proxy (datasource-micrometer)
 * attaches every such bean, which would count each statement twice.
 */
public class SqlStatementCounter {

    private final AtomicLong statements = new AtomicLong();

    private final QueryExecutionListener listener = new QueryExecutionListener() {
        @Override
        public void beforeQuery(ExecutionInfo execInfo, List<QueryInfo> queryInfoList) {
        }

        @Override
        public void afterQuery(ExecutionInfo execInfo, List<QueryInfo> queryInfoList) {
            statements.addAndGet(queryInfoList.size());
        }
    };

    public long count() {
        return statements.get();
    }

    @TestConfiguration(proxyBeanMethods = false)
    public static class Config {

        @Bean
        SqlStatementCounter sqlStatementCounter() {
            return new SqlStatementCounter();
        }

        @Bean
        static BeanPostProcessor countingDataSource(org.springframework.beans.factory.ObjectProvider<SqlStatementCounter> counter) {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) {
                    return bean instanceof DataSource dataSource && !(bean instanceof net.ttddyy.dsproxy.support.ProxyDataSource)
                            ? ProxyDataSourceBuilder.create(dataSource).listener(counter.getObject().listener).build()
                            : bean;
                }
            };
        }
    }
}
