package com.example.loadtest_demo.monitoring;

public record RuntimeIdentity(
        String cluster,
        String namespace,
        String deployment,
        String podName,
        String kubeNode,
        String host) {

    public RuntimeIdentity(MonitoringProperties properties) {
        this(
                normalize(properties.getIdentity().getCluster()),
                normalize(properties.getIdentity().getNamespace()),
                normalize(properties.getIdentity().getDeployment()),
                normalize(properties.getIdentity().getPodName()),
                normalize(properties.getIdentity().getKubeNode()),
                normalize(properties.getIdentity().getHost()));
    }

    private static String normalize(String value) {
        return value == null || value.isBlank() ? "unknown" : value;
    }
}
