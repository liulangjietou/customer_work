package com.richard.fyoung.customeradmin.sftp.file;

import com.richard.fyoung.customeradmin.common.result.Result;
import com.richard.fyoung.customeradmin.common.result.ResultCode;
import com.richard.fyoung.customertools.sftp.SftpFailure;
import org.springframework.core.annotation.Order;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Order(0)
@RestControllerAdvice(basePackages = "com.richard.fyoung.customeradmin.sftp")
class SftpAdvice {
    @ExceptionHandler(HttpMessageNotReadableException.class)
    Result<Void> malformed() {
        return Result.failure(ResultCode.PARAM_INVALID, "请求格式错误，请检查参数或授权项");
    }

    @ExceptionHandler(SftpFailure.class)
    Result<Void> failure(SftpFailure error) {
        return Result.failure(ResultCode.PARAM_INVALID, error.getMessage());
    }
}
