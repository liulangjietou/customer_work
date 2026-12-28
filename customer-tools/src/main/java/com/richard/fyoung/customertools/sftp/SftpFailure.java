package com.richard.fyoung.customertools.sftp;

/** 面向调用端的错误说明。底层异常可能含远端路径、协议数据，不直接对外回显。 */
public final class SftpFailure extends RuntimeException {
    public SftpFailure(String message) {
        super(message);
    }

    public SftpFailure(String message, Throwable cause) {
        super(message, cause);
    }
}
