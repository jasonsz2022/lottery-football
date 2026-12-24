package com.eason.worldcup.integration.oddsharvester;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.util.List;

/** Reflection-only fixtures for exercising otherwise application-private trust roots. */
public final class TrustedH2HTestAccess {
    private TrustedH2HTestAccess() { }

    public static VerifiedH2HIdentityRegistry identityRegistry(
            List<VerifiedH2HIdentityRegistry.TeamMapping> teams,
            List<VerifiedH2HIdentityRegistry.CompetitionMapping> competitions,
            List<VerifiedH2HIdentityRegistry.FixtureBinding> bindings) {
        try {
            Constructor<VerifiedH2HIdentityRegistry> constructor =
                    VerifiedH2HIdentityRegistry.class.getDeclaredConstructor(List.class, List.class, List.class);
            constructor.setAccessible(true);
            return constructor.newInstance(teams, competitions, bindings);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Unable to construct isolated identity registry fixture", failure);
        }
    }

    public static FootballDataUkH2HTrustedSignerRegistryLoader signerLoader(
            InputStream input, ObjectMapper mapper) {
        try {
            Constructor<FootballDataUkH2HTrustedSignerRegistryLoader> constructor =
                    FootballDataUkH2HTrustedSignerRegistryLoader.class.getDeclaredConstructor(
                            InputStream.class, ObjectMapper.class);
            constructor.setAccessible(true);
            return constructor.newInstance(input, mapper);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Unable to construct isolated signer registry fixture", failure);
        }
    }
}
