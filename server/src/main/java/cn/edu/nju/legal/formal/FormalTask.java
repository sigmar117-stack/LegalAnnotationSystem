package cn.edu.nju.legal.formal;

import java.time.Instant;
import java.util.List;

/** Immutable task aggregate. Personal progress and finalization are separate from the task stage. */
public record FormalTask(String id, String teamId, String name, String guideVersion,
                         Instant deadline, Stage stage, String createdBy, Instant createdAt,
                         List<String> curatorIds, List<Item> items) {
    public FormalTask {
        curatorIds = List.copyOf(curatorIds);
        items = List.copyOf(items);
    }

    public enum Stage { DRAFT, ANNOTATING, REVIEWING, OUTPUT }
    public enum Progress { NOT_STARTED, IN_PROGRESS, SUBMITTED }

    public record Item(String id, String revisionId, Instant deadline, String finalCuratorId,
                       long sourceSetRev, boolean finalized, List<Assignment> assignments) {
        public Item {
            assignments = List.copyOf(assignments);
        }

        public List<Assignment> activeAssignments() {
            return assignments.stream().filter(Assignment::active).toList();
        }

        boolean hasCollectedFormalSubmissions() {
            List<Assignment> active = activeAssignments();
            return active.stream().map(Assignment::userId).distinct().count() >= 2
                    && active.stream().allMatch(a -> a.progress() == Progress.SUBMITTED);
        }

        public Item withAssignments(List<Assignment> updated, boolean candidatesChanged) {
            return new Item(id, revisionId, deadline, finalCuratorId,
                    sourceSetRev + (candidatesChanged ? 1 : 0), finalized, updated);
        }

        public Item finalizeItem() {
            return new Item(id, revisionId, deadline, finalCuratorId, sourceSetRev, true, assignments);
        }

        public Item withFinalCurator(String curatorId) {
            return new Item(id, revisionId, deadline, curatorId, sourceSetRev, finalized, assignments);
        }
    }

    public record Assignment(String id, String userId, Instant deadline, boolean active,
                             Progress progress, String replacesAssignmentId) {
        public Assignment deactivate() {
            return new Assignment(id, userId, deadline, false, progress, replacesAssignmentId);
        }

        public Assignment withDeadline(Instant updated) {
            return new Assignment(id, userId, updated, active, progress, replacesAssignmentId);
        }

        public Assignment withProgress(Progress updated) {
            return new Assignment(id, userId, deadline, active, updated, replacesAssignmentId);
        }
    }

    public Instant effectiveDeadline(Item item, Assignment assignment) {
        if (assignment.deadline() != null) return assignment.deadline();
        if (item.deadline() != null) return item.deadline();
        return deadline;
    }

    boolean hasAnnotationHandoff(String memberId) {
        return items.stream().filter(item -> !item.finalized())
                .flatMap(item -> item.assignments().stream())
                .anyMatch(assignment -> assignment.active() && assignment.userId().equals(memberId));
    }

    boolean hasCuratorHandoff(String memberId) {
        return stage != Stage.OUTPUT && curatorIds.contains(memberId);
    }

    public FormalTask withStage(Stage updated) {
        return new FormalTask(id, teamId, name, guideVersion, deadline, updated,
                createdBy, createdAt, curatorIds, items);
    }

    public FormalTask withItem(Item updated) {
        return new FormalTask(id, teamId, name, guideVersion, deadline, stage,
                createdBy, createdAt, curatorIds,
                items.stream().map(item -> item.id().equals(updated.id()) ? updated : item).toList());
    }

    public FormalTask withCurators(List<String> curators, List<Item> updatedItems) {
        return new FormalTask(id, teamId, name, guideVersion, deadline, stage,
                createdBy, createdAt, curators, updatedItems);
    }

    public Stage stageAfterAssignmentChange() {
        if (stage == Stage.DRAFT || stage == Stage.OUTPUT) return stage;
        return hasCollectedFormalSubmissions() ? Stage.REVIEWING : Stage.ANNOTATING;
    }

    boolean hasCollectedFormalSubmissions() {
        return items.stream().filter(item -> !item.finalized()).allMatch(Item::hasCollectedFormalSubmissions);
    }
}
