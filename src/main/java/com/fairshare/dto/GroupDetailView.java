package com.fairshare.dto;

import com.fairshare.model.ExpenseGroup;
import com.fairshare.model.GroupRole;
import java.util.List;

public record GroupDetailView(
        ExpenseGroup group,
        GroupRole currentUserRole,
        List<GroupMemberView> members
) {
}
