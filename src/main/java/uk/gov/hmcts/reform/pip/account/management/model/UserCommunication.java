package uk.gov.hmcts.reform.pip.account.management.model;

import io.hypersistence.utils.hibernate.type.array.ListArrayType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.EntityListeners;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Type;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Data
@AllArgsConstructor
@NoArgsConstructor
@Entity
@Table
@EntityListeners(AuditingEntityListener.class)
public class UserCommunication {
    private static final String TEXT_ARRAY = "text[]";

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    @Column(columnDefinition = "uuid", insertable = false, updatable = false, nullable = false)
    private UUID id;

    @Enumerated(EnumType.STRING)
    private AudienceType audienceType;

    @Size(max = 500, message = "Message must be less than 500 characters")
    @Column(length = 500)
    private String message;

    @Size(max = 500, message = "Welsh message must be less than 500 characters")
    @Column(length = 500)
    private String welshMessage;

    @Type(ListArrayType.class)
    @Column(name = "user_provenances", columnDefinition = TEXT_ARRAY)
    private List<String> userProvenances;

    @Type(ListArrayType.class)
    @Column(name = "user_roles", columnDefinition = TEXT_ARRAY)
    private List<String> userRoles;

    @Type(ListArrayType.class)
    @Column(name = "sub_jurisdictions", columnDefinition = TEXT_ARRAY)
    private List<String> subJurisdictions;

    @Type(ListArrayType.class)
    @Column(name = "venues", columnDefinition = "integer[]")
    private List<Integer> venues;

    @Schema(hidden = true)
    @CreatedDate
    private LocalDateTime createdDate;

    @Schema(hidden = true)
    @LastModifiedDate
    private LocalDateTime lastUpdatedDate;
}
