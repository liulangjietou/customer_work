package com.richard.fyoung.customeradmin.tenant.offboarding.service;

import java.util.List;

/** 归档之后数据又发生变化；此时尚未删除任何数据。 */
class ArchiveStaleException extends RuntimeException {

    ArchiveStaleException(List<String> changedItems) {
        super("归档后以下数据有变化，未删除任何数据，请重新归档并交付：" + String.join("、", changedItems));
    }
}
