package com.synapsecalyx.sentrax.dao;

import com.synapsecalyx.sentrax.model.RuleConfig;

import java.util.List;
import java.util.Map;

public interface RuleConfigDAO {
    List<RuleConfig> findAll();
    Map<String, RuleConfig> findAllAsMap();
    void saveOrUpdate(RuleConfig config);
}
