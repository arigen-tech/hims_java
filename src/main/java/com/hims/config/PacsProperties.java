package com.hims.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class PacsProperties {

    @Value("${pacs.weasis.connector.url}")
    private String weasisConnectorUrl;

    @Value("${pacs.ohif.connector.url}")
    private String ohifConnectorUrl;

    public String getWeasisConnectorUrl() {
        return weasisConnectorUrl;
    }
    public String getOhifConnectorUrl() {
        return ohifConnectorUrl;
    }
}
