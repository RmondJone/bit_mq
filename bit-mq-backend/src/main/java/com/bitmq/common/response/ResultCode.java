package com.bitmq.common.response;

import lombok.Getter;

@Getter
public enum ResultCode {
    SUCCESS(200, "操作成功"),
    BAD_REQUEST(400, "请求参数错误"),
    UNAUTHORIZED(401, "未授权访问"),
    FORBIDDEN(403, "无权访问此资源"),
    NOT_FOUND(404, "请求资源不存在"),
    INTERNAL_SERVER_ERROR(500, "系统内部繁忙，请稍后再试"),
    EXCHANGE_API_ERROR(1001, "交易所接口调用失败"),
    STRATEGY_RUNNING(1002, "当前策略正在运行中"),
    STRATEGY_NOT_RUNNING(1003, "当前策略未处于运行状态"),
    POSITION_ALREADY_EXISTS(1004, "已有同币种活动持仓，禁止重复开仓"),
    LLM_DECISION_ERROR(1005, "大模型量化决策解析异常"),
    RISK_CIRCUIT_BREAKER(1006, "触发黑天鹅风控熔断，拒绝操作");

    private final int code;
    private final String message;

    ResultCode(int code, String message) {
        this.code = code;
        this.message = message;
    }
}
