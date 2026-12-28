package com.richard.fyoung.customeradmin.sftp.connection;

/** 操作权限单独判定，例如编辑者不自动拥有删除、下载权限。 */
public enum SftpPermission {
    READ, EDIT, UPLOAD, DOWNLOAD, DELETE, MANAGE
}
