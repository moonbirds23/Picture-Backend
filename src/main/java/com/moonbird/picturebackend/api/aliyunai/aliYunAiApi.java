package com.moonbird.picturebackend.api.aliyunai;

import cn.hutool.core.util.StrUtil;
import cn.hutool.http.ContentType;
import cn.hutool.http.Header;
import cn.hutool.http.HttpRequest;
import cn.hutool.http.HttpResponse;
import cn.hutool.json.JSONUtil;
import com.moonbird.picturebackend.api.aliyunai.model.CreateOutPaintingTaskRequest;
import com.moonbird.picturebackend.api.aliyunai.model.CreateOutPaintingTaskResponse;
import com.moonbird.picturebackend.api.aliyunai.model.GetOutPaintingTaskResponse;
import com.moonbird.picturebackend.exception.BusinessException;
import com.moonbird.picturebackend.exception.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class aliYunAiApi {
    // 读取配置信息
    @Value("${aliYunAi.apiKey}")
    private String apiKey;

    public static final String CREATE_OUT_PAINTING_TASK_URL = "https://dashscope.aliyuncs.com/api/v1/services/aigc/image2image/out-painting";

    public static final String GET_OUT_PAINTING_TASK_URL = "https://dashscope.aliyuncs.com/api/v1/tasks/%s";

    /**
     * 创建任务
     * 发送请求
     * '{
     * curl --location --request POST CREATE_OUT_PAINTING_TASK_URL \
     * --header "Authorization: Bearer $DASHSCOPE_API_KEY" \
     * --header 'X-DashScope-Async: enable' \
     * --header 'Content-Type: application/json' \
     * --data '{
     * ...........
     * }
     * }'
     *
     * @param createOutPaintingTaskRequest
     * @return
     */
    public CreateOutPaintingTaskResponse createOutPaintingTask(CreateOutPaintingTaskRequest createOutPaintingTaskRequest) {
        if (createOutPaintingTaskRequest == null) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "阔图数据为空");
        }
        HttpRequest httpRequest = HttpRequest.post(CREATE_OUT_PAINTING_TASK_URL)
                .header(Header.AUTHORIZATION, "Bearer " + apiKey)
                .header("X-DashScope-Async", "enable")
                //使用 Hutool常量，等价与.header("Content-Type", "application/json")
                .header(Header.CONTENT_TYPE, ContentType.JSON.getValue())
                .body(JSONUtil.toJsonStr(createOutPaintingTaskRequest));
        try (HttpResponse httpResponse = httpRequest.execute()) {
            if (!httpResponse.isOk()) {
                log.error("请求异常：{}", httpResponse.body());
                throw new BusinessException(ErrorCode.OPERATION_ERROR, "AI 扩图失败");
            }
            //这里的.class用于：告诉JSON转换器要将JSON数据转换成哪种类型的Java对象
            CreateOutPaintingTaskResponse response = JSONUtil.toBean(httpResponse.body(), CreateOutPaintingTaskResponse.class);
            String errorCode = response.getCode();
            if (StrUtil.isNotBlank(errorCode)) {// 非空则失败
                String errorMessage = response.getMessage();
                log.error("AI 扩图失败，errorCode:{},errorMessage:{}", errorCode, errorMessage);
                throw new BusinessException(ErrorCode.OPERATION_ERROR, "AI扩图接口响应异常");
            }
            return response;
        }
    }

    /***
     * 查询创建的任务
     * curl -X GET \
     * --header "Authorization: Bearer $DASHSCOPE_API_KEY" \
     * https://dashscope.aliyuncs.com/api/v1/tasks/
     *
     * @param taskId
     * @return
     */
    public GetOutPaintingTaskResponse getOutPaintingTask(String taskId) {
        if (StrUtil.isBlank(taskId)) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "任务id不能为空");
        }
        //用 taskId 的值替换 GET_OUT_PAINTING_TASK_URL 中的 %s 占位符
        try (HttpResponse httpResponse = HttpRequest.get(String.format(GET_OUT_PAINTING_TASK_URL, taskId))
                .header(Header.AUTHORIZATION, "Bearer " + apiKey)
                .execute()) {
            if (!httpResponse.isOk()) {
                throw new BusinessException(ErrorCode.OPERATION_ERROR, "获取任务失败");
            }
            return JSONUtil.toBean(httpResponse.body(), GetOutPaintingTaskResponse.class);
        }
    }
}
