package com.dati.permission.server.controller;

import com.dati.base.pojo.IdResponse;
import com.dati.base.pojo.PageReq;
import com.dati.base.pojo.PageResponse;
import com.dati.permission.domain.service.UserAttributeService;
import com.dati.permission.server.assembler.UserAttributeAssembler;
import com.dati.permission.server.pojo.SetUserAttributesRequest;
import com.dati.permission.server.pojo.UserAttributeSettingVO;
import com.dati.permission.server.pojo.UserAttributeUserVO;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/v1/users")
public class UserAttributeController {

    private final UserAttributeService userAttributeService;
    private final UserAttributeAssembler assembler;

    public UserAttributeController(UserAttributeService userAttributeService,
                                   UserAttributeAssembler assembler) {
        this.userAttributeService = userAttributeService;
        this.assembler = assembler;
    }

    @GetMapping
    public PageResponse<UserAttributeUserVO> listUsers(
            @Valid PageReq pageReq,
            @RequestParam(name = "keyword", required = false) String keyword,
            @RequestParam(name = "missing_attribute", required = false) String missingAttribute) {
        return assembler.toUserPage(
                userAttributeService.listUsers(pageReq, keyword, missingAttribute));
    }

    @GetMapping("/{userId}/attributes")
    public List<UserAttributeSettingVO> listUserAttributes(@PathVariable String userId) {
        return assembler.toSettingVOs(userAttributeService.listUserAttributes(userId));
    }

    @PutMapping("/{userId}/attributes")
    public IdResponse setUserAttributes(@PathVariable String userId,
                                        @Valid @RequestBody SetUserAttributesRequest request) {
        userAttributeService.setUserAttributes(userId, request.getValues());
        return new IdResponse(userId);
    }
}
