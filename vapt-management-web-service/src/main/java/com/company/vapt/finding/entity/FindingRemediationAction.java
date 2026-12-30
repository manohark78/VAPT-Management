package com.company.vapt.finding.entity;

import jakarta.persistence.Transient;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public class FindingRemediationAction {
    private UUID id;
    @Transient private Finding finding;
    private String actionType;
    private LocalDate selectedDate;
    private String remediationOwner;
    private String actorUserId;
    private Instant createdAt;
    protected FindingRemediationAction() { }
    public FindingRemediationAction(UUID id, Finding finding, String actionType, LocalDate selectedDate, String actor, Instant createdAt) {
        this.id=id; this.finding=finding; this.actionType=actionType; this.selectedDate=selectedDate; this.actorUserId=actor; this.createdAt=createdAt;
    }
    public void setRemediationOwner(String owner){this.remediationOwner=owner;}
    public static String apiActionType(String storedActionType) {
        return "ALREADY_REMEDIATED".equals(storedActionType) ? "REMEDIATED" : storedActionType;
    }
    public String getRemediationOwner(){return remediationOwner;}
    public UUID getId(){return id;} public Finding getFinding(){return finding;} public String getActionType(){return actionType;}
    public LocalDate getSelectedDate(){return selectedDate;} public String getActorUserId(){return actorUserId;} public Instant getCreatedAt(){return createdAt;}
}

