package com.dati.permission.server.controller;

import com.dati.base.pojo.IdResponse;
import com.dati.permission.domain.model.UserAttributeDef;
import com.dati.permission.domain.service.UserAttributeService;
import com.dati.permission.server.assembler.UserAttributeAssembler;
import com.dati.permission.server.pojo.CreateUserAttributeDefRequest;
import com.dati.permission.server.pojo.UpdateUserAttributeDefRequest;
import com.dati.permission.server.pojo.UserAttributeDefVO;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/v1/user-attribute-defs")
public class UserAttributeDefController {

    private final UserAttributeService userAttributeService;
    private final UserAttributeAssembler assembler;

    public UserAttributeDefController(UserAttributeService userAttributeService,
                                      UserAttributeAssembler assembler) {
        this.userAttributeService = userAttributeService;
        this.assembler = assembler;
    }

    @GetMapping
    public List<UserAttributeDefVO> listDefs() {
        return assembler.toDefVOs(userAttributeService.listDefs());
    }

    @PostMapping
    public IdResponse createDef(@Valid @RequestBody CreateUserAttributeDefRequest request) {
        UserAttributeDef def = new UserAttributeDef();
        def.setKey(request.getKey());
        def.setDisplayName(request.getDisplayName());
        def.setType(request.getType());
        def.setDescription(request.getDescription());
        assembler.fillCreateAudit(def);
        return new IdResponse(userAttributeService.createDef(def));
    }

    @PutMapping("/{id}")
    public IdResponse updateDef(@PathVariable String id,
                                @Valid @RequestBody UpdateUserAttributeDefRequest request) {
        UserAttributeDef update = new UserAttributeDef();
        update.setDisplayName(request.getDisplayName());
        update.setDescription(request.getDescription());
        assembler.fillUpdateAudit(update);
        userAttributeService.updateDef(id, update);
        return new IdResponse(id);
    }

    @DeleteMapping("/{id}")
    public IdResponse deleteDef(@PathVariable String id) {
        userAttributeService.deleteDef(id);
        return new IdResponse(id);
    }
}
