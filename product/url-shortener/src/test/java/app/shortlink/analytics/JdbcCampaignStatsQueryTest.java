package app.shortlink.analytics;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import app.shortlink.domain.OwnerId;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;

class JdbcCampaignStatsQueryTest {

    @Test
    void transactionBeginFailureIsTranslatedToDataAccessException() {
        JdbcClient jdbc = mock(JdbcClient.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        CannotCreateTransactionException cause = new CannotCreateTransactionException("no connection");
        when(txManager.getTransaction(any(TransactionDefinition.class))).thenThrow(cause);

        JdbcCampaignStatsQuery query = new JdbcCampaignStatsQuery(jdbc, txManager);

        assertThatThrownBy(() -> query.statsFor(new OwnerId("alice"), "Spring"))
                .isInstanceOf(DataAccessException.class)
                .hasCause(cause);
        verifyNoInteractions(jdbc);
    }
}
