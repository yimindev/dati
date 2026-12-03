package com.dati.permission.server.assembler;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.pojo.PageResponse;
import com.dati.permission.domain.model.UserAttributeDef;
import com.dati.permission.domain.model.UserAttributeDefUsage;
import com.dati.permission.domain.model.UserAttributeState;
import com.dati.permission.domain.model.UserAttributeUserSummary;
import com.dati.permission.server.pojo.UserAttributeDefVO;
import com.dati.permission.server.pojo.UserAttributeSettingVO;
import com.dati.permission.server.pojo.UserAttributeUserVO;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.List;

@Component
public class UserAttributeAssembler {

    public void fillCreateAudit(UserAttributeDef def) {
        User user = RequestContext.getUser();
        def.setCreatedBy(user.getId());
        def.setUpdatedBy(user.getId());
    }

    public void fillUpdateAudit(UserAttributeDef def) {
        def.setUpdatedBy(RequestContext.getUser().getId());
    }

    public List<UserAttributeDefVO> toDefVOs(List<UserAttributeDefUsage> usages) {
        return usages.stream().map(this::toVO).toList();
    }

    public UserAttributeDefVO toVO(UserAttributeDefUsage usage) {
        UserAttributeDef def = usage.definition();
        UserAttributeDefVO vo = new UserAttributeDefVO();
        vo.setId(def.getId());
        vo.setKey(def.getKey());
        vo.setDisplayName(def.getDisplayName());
        vo.setType(def.getType());
        vo.setDescription(def.getDescription());
        vo.setUsageCount(usage.usageCount());
        vo.setCreatedAt(def.getCreatedAt());
        vo.setUpdatedAt(def.getUpdatedAt());
        return vo;
    }

    public List<UserAttributeSettingVO> toSettingVOs(List<UserAttributeState> states) {
        return states.stream().map(this::toVO).toList();
    }

    public UserAttributeSettingVO toVO(UserAttributeState state) {
        UserAttributeSettingVO vo = new UserAttributeSettingVO();
        vo.setKey(state.definition().getKey());
        vo.setDisplayName(state.definition().getDisplayName());
        vo.setType(state.definition().getType());
        vo.setDescription(state.definition().getDescription());
        vo.setValue(state.valueText());
        vo.setSet(state.isSet());
        return vo;
    }

    public PageResponse<UserAttributeUserVO> toUserPage(Page<UserAttributeUserSummary> page) {
        return PageResponse.of(page.map(summary -> {
            UserAttributeUserVO vo = new UserAttributeUserVO();
            vo.setId(summary.id());
            vo.setName(summary.name());
            vo.setDisplayName(summary.displayName());
            vo.setSetAttributeKeys(new LinkedHashSet<>(summary.setAttributeKeys()));
            return vo;
        }));
    }
}
