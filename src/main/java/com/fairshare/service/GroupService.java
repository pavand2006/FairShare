package com.fairshare.service;

import com.fairshare.dto.CreateGroupRequest;
import com.fairshare.dto.GroupBalanceSummary;
import com.fairshare.dto.GroupDetailView;
import com.fairshare.dto.GroupMemberView;
import com.fairshare.dto.GroupSummaryView;
import com.fairshare.dto.MemberBalanceView;
import com.fairshare.model.ExpenseGroup;
import com.fairshare.model.GroupMember;
import com.fairshare.model.GroupRole;
import com.fairshare.model.MembershipStatus;
import com.fairshare.model.User;
import com.fairshare.repository.ExpenseGroupRepository;
import com.fairshare.repository.GroupMemberRepository;
import com.fairshare.repository.UserRepository;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GroupService {

    private static final String INVITE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int INVITE_CODE_LENGTH = 8;

    private final ExpenseGroupRepository expenseGroupRepository;
    private final GroupMemberRepository groupMemberRepository;
    private final UserRepository userRepository;
    private final BalanceService balanceService;
    private final SecureRandom secureRandom = new SecureRandom();

    public GroupService(
            ExpenseGroupRepository expenseGroupRepository,
            GroupMemberRepository groupMemberRepository,
            UserRepository userRepository,
            BalanceService balanceService) {
        this.expenseGroupRepository = expenseGroupRepository;
        this.groupMemberRepository = groupMemberRepository;
        this.userRepository = userRepository;
        this.balanceService = balanceService;
    }

    @Transactional
    public ExpenseGroup createGroup(Long userId, CreateGroupRequest request) {
        String inviteCode = generateUniqueInviteCode();
        String description = (request.getDescription() == null || request.getDescription().isBlank())
                ? null
                : request.getDescription().trim();

        ExpenseGroup group = new ExpenseGroup(
                request.getName().trim(),
                description,
                request.getCategory(),
                inviteCode,
                userId
        );
        ExpenseGroup savedGroup = expenseGroupRepository.save(group);

        GroupMember ownerMembership = new GroupMember(savedGroup.getId(), userId, GroupRole.OWNER);
        groupMemberRepository.save(ownerMembership);

        return savedGroup;
    }

    @Transactional
    public ExpenseGroup joinGroup(Long userId, String rawInviteCode) {
        String normalizedCode = rawInviteCode == null ? "" : rawInviteCode.trim().toUpperCase(Locale.ROOT);
        ExpenseGroup group = expenseGroupRepository.findByInviteCodeAndDeletedFalse(normalizedCode)
                .orElseThrow(() -> new InvalidInviteCodeException("Invalid invitation code. Please check and try again."));

        expenseGroupRepository.findActiveByIdForUpdate(group.getId())
                .orElseThrow(() -> new InvalidInviteCodeException("Invalid invitation code. Please check and try again."));

        Optional<GroupMember> existingOpt = groupMemberRepository.findByGroupIdAndUserId(group.getId(), userId);
        if (existingOpt.isPresent()) {
            GroupMember existing = existingOpt.get();
            if (existing.getStatus() == MembershipStatus.ACTIVE) {
                throw new AlreadyGroupMemberException("You are already a member of this group.");
            }
            existing.setStatus(MembershipStatus.ACTIVE);
            existing.setRole(GroupRole.MEMBER);
            existing.setLeftAt(null);
            groupMemberRepository.save(existing);
            return group;
        }

        groupMemberRepository.save(new GroupMember(group.getId(), userId, GroupRole.MEMBER));
        return group;
    }

    @Transactional(readOnly = true)
    public List<GroupSummaryView> getUserGroups(Long userId) {
        List<ExpenseGroup> groups = expenseGroupRepository.findAllByMemberUserIdOrderByCreatedAtDesc(userId);
        if (groups.isEmpty()) {
            return List.of();
        }

        Map<Long, GroupRole> roleByGroupId = groupMemberRepository.findByUserIdAndStatus(userId, MembershipStatus.ACTIVE)
                .stream()
                .collect(Collectors.toMap(GroupMember::getGroupId, GroupMember::getRole));

        return groups.stream()
                .map(group -> new GroupSummaryView(
                        group.getId(),
                        group.getName(),
                        group.getDescription(),
                        group.getCategory(),
                        group.getInviteCode(),
                        roleByGroupId.getOrDefault(group.getId(), GroupRole.MEMBER),
                        groupMemberRepository.countByGroupIdAndStatus(group.getId(), MembershipStatus.ACTIVE),
                        group.getCreatedAt()
                ))
                .toList();
    }

    @Transactional(readOnly = true)
    public GroupDetailView getGroupDetailForMember(Long groupId, Long userId) {
        ExpenseGroup group = expenseGroupRepository.findByIdAndDeletedFalse(groupId)
                .orElseThrow(() -> new GroupNotFoundException("Group not found."));

        GroupMember currentMember = groupMemberRepository
                .findByGroupIdAndUserIdAndStatus(groupId, userId, MembershipStatus.ACTIVE)
                .orElseThrow(() -> new GroupAccessDeniedException("You are not a member of this group."));

        List<GroupMember> activeMembers = groupMemberRepository
                .findByGroupIdAndStatusOrderByJoinedAtAsc(groupId, MembershipStatus.ACTIVE);
        List<Long> userIds = activeMembers.stream().map(GroupMember::getUserId).toList();
        Map<Long, User> usersById = userRepository.findAllById(userIds).stream()
                .collect(Collectors.toMap(User::getId, Function.identity()));

        List<GroupMemberView> memberViews = activeMembers.stream()
                .map(member -> {
                    User user = usersById.get(member.getUserId());
                    String name = user != null ? user.getName() : "Member";
                    String email = user != null ? user.getEmail() : "";
                    return new GroupMemberView(
                            member.getUserId(),
                            name,
                            email,
                            member.getRole(),
                            member.getJoinedAt()
                    );
                })
                .toList();

        return new GroupDetailView(group, currentMember.getRole(), memberViews);
    }

    @Transactional
    public void deleteGroup(Long groupId, Long userId, String confirmationName) {
        ExpenseGroup group = expenseGroupRepository.findActiveByIdForUpdate(groupId)
                .orElseThrow(() -> new GroupNotFoundException("Group not found."));

        GroupMember member = groupMemberRepository
                .findByGroupIdAndUserIdAndStatus(groupId, userId, MembershipStatus.ACTIVE)
                .orElseThrow(() -> new GroupAccessDeniedException("You are not a member of this group."));

        if (member.getRole() != GroupRole.OWNER) {
            throw new GroupAccessDeniedException("Only the group owner can delete this group.");
        }

        if (confirmationName == null || !confirmationName.trim().equals(group.getName())) {
            throw new InvalidGroupOperationException("Group name confirmation does not match.");
        }

        GroupBalanceSummary balances = balanceService.calculateGroupBalances(groupId, userId);
        boolean hasUnsettled = balances.memberBalances().stream()
                .map(MemberBalanceView::netBalance)
                .anyMatch(net -> net.compareTo(BigDecimal.ZERO) != 0);
        if (hasUnsettled) {
            throw new InvalidGroupOperationException("Cannot delete group while members have unsettled balances.");
        }

        group.setDeleted(true);
        group.setDeletedAt(Instant.now());
        group.setDeletedBy(userId);
        expenseGroupRepository.save(group);
    }

    @Transactional
    public void leaveGroup(Long groupId, Long userId) {
        expenseGroupRepository.findActiveByIdForUpdate(groupId)
                .orElseThrow(() -> new GroupNotFoundException("Group not found."));

        GroupMember member = groupMemberRepository
                .findByGroupIdAndUserIdAndStatus(groupId, userId, MembershipStatus.ACTIVE)
                .orElseThrow(() -> new GroupAccessDeniedException("You are not a member of this group."));

        if (member.getRole() == GroupRole.OWNER) {
            throw new InvalidGroupOperationException(
                    "Transfer ownership to another active member before leaving this group.");
        }

        GroupBalanceSummary balances = balanceService.calculateGroupBalances(groupId, userId);
        if (balances.currentUserNetBalance().compareTo(BigDecimal.ZERO) != 0) {
            throw new InvalidGroupOperationException("You can only leave a group when your net balance is ₹0.00.");
        }

        member.setStatus(MembershipStatus.INACTIVE);
        member.setLeftAt(Instant.now());
        groupMemberRepository.save(member);
    }

    @Transactional
    public void transferOwnership(Long groupId, Long currentOwnerId, Long newOwnerUserId) {
        expenseGroupRepository.findActiveByIdForUpdate(groupId)
                .orElseThrow(() -> new GroupNotFoundException("Group not found."));

        GroupMember currentOwner = groupMemberRepository
                .findByGroupIdAndUserIdAndStatus(groupId, currentOwnerId, MembershipStatus.ACTIVE)
                .orElseThrow(() -> new GroupAccessDeniedException("You are not a member of this group."));

        if (currentOwner.getRole() != GroupRole.OWNER) {
            throw new GroupAccessDeniedException("Only the current group owner can transfer ownership.");
        }

        if (newOwnerUserId == null || newOwnerUserId.equals(currentOwnerId)) {
            throw new InvalidGroupOperationException("Select another active member to transfer ownership to.");
        }

        GroupMember newOwner = groupMemberRepository
                .findByGroupIdAndUserIdAndStatus(groupId, newOwnerUserId, MembershipStatus.ACTIVE)
                .orElseThrow(() -> new InvalidGroupOperationException("Selected user is not an active member of this group."));

        currentOwner.setRole(GroupRole.MEMBER);
        newOwner.setRole(GroupRole.OWNER);
        groupMemberRepository.save(currentOwner);
        groupMemberRepository.save(newOwner);
    }

    private String generateUniqueInviteCode() {
        for (int attempt = 0; attempt < 10; attempt++) {
            String candidate = randomCode();
            if (!expenseGroupRepository.existsByInviteCode(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("Unable to generate a unique invitation code.");
    }

    private String randomCode() {
        StringBuilder sb = new StringBuilder(INVITE_CODE_LENGTH);
        for (int i = 0; i < INVITE_CODE_LENGTH; i++) {
            sb.append(INVITE_ALPHABET.charAt(secureRandom.nextInt(INVITE_ALPHABET.length())));
        }
        return sb.toString();
    }
}
