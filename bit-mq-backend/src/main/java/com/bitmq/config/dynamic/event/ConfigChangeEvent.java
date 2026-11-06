package com.bitmq.config.dynamic.event;

import lombok.Getter;
import org.springframework.context.ApplicationEvent;

@Getter
public class ConfigChangeEvent extends ApplicationEvent {

    private final String configGroup;
    private final String configKey;
    private final String configValue;

    public ConfigChangeEvent(Object source, String configGroup, String configKey, String configValue) {
        super(source);
        this.configGroup = configGroup;
        this.configKey = configKey;
        this.configValue = configValue;
    }
}
