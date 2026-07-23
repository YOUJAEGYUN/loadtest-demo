package com.example.loadtest_demo.monitoring;

import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "monitoring")
public class MonitoringProperties {
    private List<String> allowedTestTypes = new ArrayList<>(List.of(
            "demo", "basic", "associate", "junior", "future", "professional", "sample"));
    private final Identity identity = new Identity();

    public List<String> getAllowedTestTypes() { return allowedTestTypes; }
    public void setAllowedTestTypes(List<String> value) { this.allowedTestTypes = value; }
    public Identity getIdentity() { return identity; }

    public static class Identity {
        private String cluster = "unknown";
        private String namespace = "unknown";
        private String deployment = "loadtest-demo";
        private String podName = "unknown";
        private String kubeNode = "unknown";
        private String host = "unknown";

        public String getCluster() { return cluster; }
        public void setCluster(String value) { this.cluster = value; }
        public String getNamespace() { return namespace; }
        public void setNamespace(String value) { this.namespace = value; }
        public String getDeployment() { return deployment; }
        public void setDeployment(String value) { this.deployment = value; }
        public String getPodName() { return podName; }
        public void setPodName(String value) { this.podName = value; }
        public String getKubeNode() { return kubeNode; }
        public void setKubeNode(String value) { this.kubeNode = value; }
        public String getHost() { return host; }
        public void setHost(String value) { this.host = value; }
    }
}
