package com.bitmq.config.dynamic;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bitmq.config.dynamic.event.ConfigChangeEvent;
import com.bitmq.config.security.AesCryptoUtil;
import com.bitmq.domain.entity.SystemConfig;
import com.bitmq.mapper.SystemConfigMapper;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Service
@RequiredArgsConstructor
public class DynamicConfigService {

    private final SystemConfigMapper systemConfigMapper;
    private final AesCryptoUtil aesCryptoUtil;
    private final ApplicationEventPublisher eventPublisher;

    private final Map<String, String> configCache = new ConcurrentHashMap<>();

    @PostConstruct
    public void init() {
        refreshCache();
    }

    public synchronized void refreshCache() {
        try {
            List<SystemConfig> list = systemConfigMapper.selectList(new LambdaQueryWrapper<>());
            if (list != null) {
                for (SystemConfig config : list) {
                    String val = config.getConfigValue();
                    if (config.getIsEncrypted() != null && config.getIsEncrypted() == 1) {
                        val = aesCryptoUtil.decrypt(val);
                    }
                    configCache.put(config.getConfigKey(), val != null ? val : "");
                }
            }
            log.info("动态配置中心初始化完成，已加载 {} 项运行时配置", configCache.size());
        } catch (Exception e) {
            log.warn("动态配置初次加载异常(可能数据库尚未初始化完成): {}", e.getMessage());
        }
    }

    public String getConfig(String key, String defaultValue) {
        String val = configCache.get(key);
        if (val == null || val.trim().isEmpty()) {
            return defaultValue;
        }
        return val;
    }

    public String getConfig(String key) {
        return getConfig(key, "");
    }

    public void updateConfig(String group, String key, String value, boolean encrypt, String description) {
        String storedValue = value;
        if (encrypt && value != null && !value.isEmpty()) {
            storedValue = aesCryptoUtil.encrypt(value);
        }

        SystemConfig existing = systemConfigMapper.selectOne(
                new LambdaQueryWrapper<SystemConfig>().eq(SystemConfig::getConfigKey, key)
        );

        if (existing != null) {
            existing.setConfigValue(storedValue);
            existing.setIsEncrypted(encrypt ? 1 : 0);
            if (description != null && !description.isEmpty()) {
                existing.setDescription(description);
            }
            systemConfigMapper.updateById(existing);
        } else {
            SystemConfig newConfig = new SystemConfig();
            newConfig.setConfigGroup(group);
            newConfig.setConfigKey(key);
            newConfig.setConfigValue(storedValue);
            newConfig.setIsEncrypted(encrypt ? 1 : 0);
            newConfig.setDescription(description);
            systemConfigMapper.insert(newConfig);
        }

        configCache.put(key, value != null ? value : "");
        log.info("运行时配置更新成功: key={}, isEncrypted={}", key, encrypt);

        eventPublisher.publishEvent(new ConfigChangeEvent(this, group, key, value));
    }

    public Map<String, String> getAllConfigMasked() {
        Map<String, String> result = new ConcurrentHashMap<>();
        for (Map.Entry<String, String> entry : configCache.entrySet()) {
            String key = entry.getKey();
            String val = entry.getValue();
            if (isSensitiveKey(key)) {
                result.put(key, maskSecret(val));
            } else {
                result.put(key, val);
            }
        }
        return result;
    }

    private boolean isSensitiveKey(String key) {
        String upper = key.toUpperCase();
        return upper.contains("KEY") || upper.contains("SECRET") || upper.contains("PASSPHRASE") || upper.contains("PASSWORD");
    }

    private String maskSecret(String secret) {
        if (secret == null || secret.length() <= 6) {
            return "******";
        }
        return secret.substring(0, 3) + "******" + secret.substring(secret.length() - 3);
    }
}
