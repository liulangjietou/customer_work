package com.richard.fyoung.customertools.sftp;

import java.util.List;

/** 当前页目录项和筛选后的总数。 */
public record SftpPage(List<SftpEntry> entries, int total) {}
