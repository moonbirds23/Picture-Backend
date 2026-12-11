package com.moonbird.picturebackend.controller;

import com.moonbird.picturebackend.annotation.AuthCheck;
import com.moonbird.picturebackend.common.BaseResponse;
import com.moonbird.picturebackend.common.ResultUtils;
import com.moonbird.picturebackend.constant.UserConstant;
import com.moonbird.picturebackend.mq.PictureOutboxService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Admin outbox inspection and dead-letter replay endpoints.
 */
@RestController
@RequestMapping("/api/v1/admin/outbox")
@RequiredArgsConstructor
public class AdminOutboxController {

    private final PictureOutboxService outboxService;

    @GetMapping
    @AuthCheck(mustRole = UserConstant.ADMIN_ROLE)
    public BaseResponse<Map<String, Object>> list(
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ResultUtils.success(outboxService.listEvents(status, page, pageSize));
    }

    @PostMapping("/{id}/replay")
    @AuthCheck(mustRole = UserConstant.ADMIN_ROLE)
    public BaseResponse<Map<String, Object>> replay(@PathVariable long id) {
        return ResultUtils.success(outboxService.replayEvent(id));
    }
}
