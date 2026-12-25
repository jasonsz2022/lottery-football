package com.eason.worldcup.integration.oddsharvester;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Supplies the safe no-evidence implementation only when no reviewed
 * server-owned EvidenceStore has been configured.
 */
@Configuration(proxyBeanMethods = false)
public class H2HHistoryEvidenceStoreConfiguration {
    @Bean
    @ConditionalOnMissingBean(VerifiedH2HHistoryEvidence.EvidenceStore.class)
    public VerifiedH2HHistoryEvidence.EvidenceStore failClosedH2HHistoryEvidenceStore() {
        return new FailClosedH2HHistoryEvidenceStore();
    }
}
