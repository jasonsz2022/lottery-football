package com.eason.worldcup.integration.oddsharvester;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.util.List;

/** Reflection-only fixtures for exercising otherwise application-private trust roots. */
public final class TrustedH2HTestAccess {
    private TrustedH2HTestAccess() { }

    public static VerifiedH2HIdentityRegistry identityRegistry(
            List<VerifiedH2HIdentityRegistry.TeamMapping> teams,
            List<VerifiedH2HIdentityRegistry.CompetitionMapping> competitions,
            List<VerifiedH2HIdentityRegistry.FixtureBinding> bindings) {
        return identityRegistry(teams, competitions, bindings, List.of());
    }

    public static VerifiedH2HIdentityRegistry identityRegistry(
            List<VerifiedH2HIdentityRegistry.TeamMapping> teams,
            List<VerifiedH2HIdentityRegistry.CompetitionMapping> competitions,
            List<VerifiedH2HIdentityRegistry.FixtureBinding> bindings,
            List<VerifiedH2HIdentityRegistry.ArtifactRowBinding> artifactRows) {
        try {
            Constructor<VerifiedH2HIdentityRegistry> constructor =
                    VerifiedH2HIdentityRegistry.class.getDeclaredConstructor(
                            List.class, List.class, List.class, List.class);
            constructor.setAccessible(true);
            return constructor.newInstance(teams, competitions, bindings, artifactRows);
        } catch (InvocationTargetException failure) {
            throw propagateConstructorFailure(
                    "Unable to construct isolated identity registry fixture", failure);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Unable to access isolated identity registry fixture constructor", failure);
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
        } catch (InvocationTargetException failure) {
            throw propagateConstructorFailure(
                    "Unable to construct isolated signer registry fixture", failure);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Unable to access isolated signer registry fixture constructor", failure);
        }
    }
    public static FootballDataUkH2HInventoryRegistryLoader inventoryLoader(
            InputStream input, ObjectMapper mapper) {
        try {
            Constructor<FootballDataUkH2HInventoryRegistryLoader> constructor =
                    FootballDataUkH2HInventoryRegistryLoader.class.getDeclaredConstructor(
                            InputStream.class, ObjectMapper.class);
            constructor.setAccessible(true);
            return constructor.newInstance(input, mapper);
        } catch (InvocationTargetException failure) {
            throw propagateConstructorFailure(
                    "Unable to construct isolated inventory registry fixture", failure);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException(
                    "Unable to access isolated inventory registry fixture constructor",
                    failure);
        }
    }
    private static RuntimeException propagateConstructorFailure(String message, InvocationTargetException failure) {
        Throwable cause = failure.getCause();
        if (cause instanceof RuntimeException runtimeFailure) {
            return runtimeFailure;
        }
        if (cause instanceof Error error) {
            throw error;
        }
        return new IllegalStateException(message, cause == null ? failure : cause);
    }
}
