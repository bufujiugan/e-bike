package com.bike.server.common;

import jakarta.validation.ConstraintViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@RestControllerAdvice
public class GlobalExceptionHandler {
    private static final Logger LOGGER = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiResponse<Void>> handleBusinessException(BusinessException exception) {
        return ResponseEntity.status(statusFor(exception.getCode()))
                .body(ApiResponse.failure(exception.getCode(), exception.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleValidationException(MethodArgumentNotValidException exception) {
        FieldError error = exception.getBindingResult().getFieldError();
        String message = error == null ? "请求参数校验失败" : readable(error);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.failure("INVALID_PARAMETER", message));
    }

    /** 注解上写了中文提示就直接用；否则把 Bean Validation 的英文默认提示换成“字段 + 中文原因”。 */
    static String readable(FieldError error) {
        String message = error.getDefaultMessage();
        if (message != null && message.codePoints().anyMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN)) return message;
        String code = error.getCode() == null ? "" : error.getCode();
        String reason = switch (code) {
            case "NotNull", "NotBlank", "NotEmpty" -> "不能为空";
            case "Pattern" -> "格式或取值不正确";
            case "Size", "Length" -> "长度或数量超出范围";
            case "Min", "DecimalMin", "Positive", "PositiveOrZero" -> "数值过小";
            case "Max", "DecimalMax" -> "数值过大";
            case "Digits" -> "金额或数字位数不正确";
            case "Email" -> "邮箱格式不正确";
            case "Future", "FutureOrPresent" -> "日期不能早于今天";
            case "Past", "PastOrPresent" -> "日期不能晚于今天";
            default -> "填写不正确";
        };
        return "「" + error.getField() + "」" + reason;
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiResponse<Void>> handleConstraintViolationException(ConstraintViolationException exception) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.failure("INVALID_PARAMETER", "请求参数校验失败"));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class, MissingServletRequestPartException.class})
    public ResponseEntity<ApiResponse<Void>> handleMalformedRequest(Exception exception) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.failure("INVALID_PARAMETER", "请求参数格式不正确"));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiResponse<Void>> handleUploadTooLarge(MaxUploadSizeExceededException exception) {
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
                .body(ApiResponse.failure("IMPORT_FILE_TOO_LARGE", "上传文件不能超过系统限制"));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiResponse<Void>> handleDataIntegrityViolation(DataIntegrityViolationException exception) {
        LOGGER.warn("数据库约束冲突，转换为业务冲突响应", exception);
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiResponse.failure("DATA_CONFLICT", "数据已被其他操作占用或存在重复记录，请刷新后重试"));
    }

    @ExceptionHandler({org.springframework.web.servlet.resource.NoResourceFoundException.class,
            org.springframework.web.HttpRequestMethodNotSupportedException.class})
    public ResponseEntity<ApiResponse<Void>> handleNotFound(Exception exception) {
        // 地址或请求方式错误属于客户端问题，不应记为系统异常或提示“系统暂时无法处理请求”。
        boolean wrongMethod = exception instanceof org.springframework.web.HttpRequestMethodNotSupportedException;
        return ResponseEntity.status(wrongMethod ? HttpStatus.METHOD_NOT_ALLOWED : HttpStatus.NOT_FOUND)
                .body(ApiResponse.failure("NOT_FOUND", wrongMethod ? "不支持该请求方式" : "请求的接口不存在"));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleSystemException(Exception exception) {
        LOGGER.error("未处理的系统异常", exception);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.failure("SYSTEM_ERROR", "系统暂时无法处理请求"));
    }

    private static HttpStatus statusFor(String code) {
        return switch (code) {
            case "UNAUTHORIZED" -> HttpStatus.UNAUTHORIZED;
            case "CUSTOMER_SCOPE_DENIED", "PERMISSION_DENIED", "FORBIDDEN", "WORKSTATION_FORBIDDEN", "PASSWORD_CHANGE_REQUIRED" -> HttpStatus.FORBIDDEN;
            case "CUSTOMER_SCOPE_CONFLICT", "DATA_CONFLICT", "PART_ALREADY_BOUND", "INVENTORY_LOCK_CONFLICT" -> HttpStatus.CONFLICT;
            default -> HttpStatus.BAD_REQUEST;
        };
    }
}
