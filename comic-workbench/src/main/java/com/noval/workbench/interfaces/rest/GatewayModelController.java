package com.noval.workbench.interfaces.rest;

import com.noval.workbench.application.GatewayModelCatalogService;
import com.noval.workbench.interfaces.rest.dto.ErrorResponse;
import com.noval.workbench.interfaces.rest.dto.GatewayModelResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.stream.Collectors;

/**
 * gateway 模型目录只读接口，供漫画设置下拉使用。
 */
@RestController
@RequestMapping("/api/gateway")
public class GatewayModelController {

    private final GatewayModelCatalogService catalogService;

    public GatewayModelController(GatewayModelCatalogService catalogService) {
        this.catalogService = catalogService;
    }

    @GetMapping("/models")
    public ResponseEntity<?> listModels(
            @RequestParam(required = false) String capability) {
        try {
            List<GatewayModelResponse> models = catalogService.listModels(capability).stream()
                    .map(GatewayModelResponse::from)
                    .collect(Collectors.toList());
            return ResponseEntity.ok((Object) models);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest()
                    .body((Object) new ErrorResponse("Bad Request", e.getMessage()));
        }
    }
}
