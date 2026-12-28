package com.richard.fyoung.customeradmin.sftp.connection.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.richard.fyoung.customeradmin.sftp.connection.SftpActivity.Kind;
import com.richard.fyoung.customeradmin.sftp.connection.SftpActivity.Location;
import com.richard.fyoung.customeradmin.sftp.connection.SftpActivity.Log;
import com.richard.fyoung.customeradmin.sftp.connection.SftpActivity.Subject;
import com.richard.fyoung.customeradmin.sftp.connection.entity.SftpConnection;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 并发配置修改和授权修改共用连接行锁，个人目录与审计以当前租户为界。 */
public interface SftpConnectionMapper extends BaseMapper<SftpConnection> {

    List<Subject> users(@Param("tenantId") String tenantId);

    List<Subject> roles(@Param("tenantId") String tenantId);

    SftpConnection lock(@Param("tenantId") String tenantId, @Param("id") long id);

    void visit(@Param("tenantId") String tenantId, @Param("userId") long userId,
               @Param("connectionId") long connectionId, @Param("kind") Kind kind, @Param("path") String path);

    List<Location> locations(@Param("tenantId") String tenantId, @Param("userId") long userId,
                             @Param("kind") Kind kind, @Param("connectionIds") List<Long> connectionIds);

    void removeBookmark(@Param("tenantId") String tenantId, @Param("userId") long userId, @Param("id") long id);

    void removeLocations(@Param("tenantId") String tenantId, @Param("connectionId") long connectionId);

    void audit(@Param("tenantId") String tenantId, @Param("userId") long userId,
               @Param("connectionId") long connectionId, @Param("action") String action,
               @Param("path") String path, @Param("success") boolean success);

    List<Log> logs(@Param("tenantId") String tenantId, @Param("connectionId") long connectionId);
}
