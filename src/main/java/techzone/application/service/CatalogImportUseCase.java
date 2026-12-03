package techzone.application.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import techzone.application.service.CatalogImportNormalizer.NormalizationResult;
import techzone.infrastructure.CatalogImportRepository;
import techzone.infrastructure.CatalogApprovalPolicy;
import techzone.infrastructure.CatalogImportRepository.BatchState;
import techzone.infrastructure.CatalogImportRepository.ApplyItemResult;
import techzone.infrastructure.CatalogImportRepository.PreparedItem;
import techzone.infrastructure.CatalogImportRepository.SourceMatch;
import techzone.infrastructure.CatalogSourceFormatException;
import techzone.infrastructure.CatalogSourceRouter;
import techzone.infrastructure.TechZoneFixtureFeedSource;

@Service
public class CatalogImportUseCase {
	private final CatalogSourceRouter source;
	private final CatalogImportNormalizer normalizer;
	private final CatalogImportRepository repository;
	private final CatalogApprovalPolicy approvalPolicy;

	public CatalogImportUseCase(CatalogSourceRouter source, CatalogImportNormalizer normalizer,
			CatalogImportRepository repository, CatalogApprovalPolicy approvalPolicy) {
		this.source = source;
		this.normalizer = normalizer;
		this.repository = repository;
		this.approvalPolicy = approvalPolicy;
	}

	public CatalogImportPreview preview(String sourceKey, String sourceLocation) {
		TechZoneFixtureFeedSource.LoadedFeed feed;
		try {
			feed = source.load(required(sourceKey, "sourceKey"), required(sourceLocation, "sourceLocation"));
		} catch (CatalogSourceFormatException exception) {
			String hash = source.fingerprint(sourceKey, sourceLocation);
			repository.saveFailedBatch(sourceKey, sourceLocation, hash, exception.getMessage());
			throw exception;
		}
		var existing = repository.findPreview(feed.sourceKey(), feed.contentHash());
		if (existing.isPresent()) {
			return existing.get();
		}

		List<NormalizationResult> normalized = feed.items().stream()
				.map(item -> normalizer.normalize(item, feed.collectedAt())).toList();
		Map<String, List<NormalizationResult>> identities = new HashMap<>();
		for (NormalizationResult result : normalized) {
			if (result.item().identityKey() != null) {
				identities.computeIfAbsent(result.item().identityKey(), ignored -> new ArrayList<>()).add(result);
			}
		}

		List<PreparedItem> plan = new ArrayList<>();
		for (NormalizationResult result : normalized) {
			CatalogImportItem item = result.item();
			String reviewReason = result.reviewReason();
			if (item.identityKey() != null && identities.get(item.identityKey()).size() > 1) {
				reviewReason = append(reviewReason, "SOURCE_SPEC_OR_IDENTITY_CONFLICT");
			}
			String action;
			if (reviewReason != null) {
				action = "REVIEW";
			} else {
				SourceMatch sourceMatch = repository.findSourceMatch(feed.sourceKey(), item.sourceItemKey());
				if (sourceMatch != null && !sourceMatch.category().equals(item.category())) {
					action = "REVIEW";
					reviewReason = "CATEGORY_CHANGE";
				} else if (sourceMatch != null && !Objects.equals(sourceMatch.productKey(),item.productIdentityKey())) {
					action = "REVIEW";
					reviewReason = "PRODUCT_MODEL_IDENTITY_REVIEW";
				} else if (sourceMatch != null && sourceMatch.collectedAt().isAfter(item.collectedAt())) {
					action = "REVIEW";
					reviewReason = "STALE_SOURCE_RECORD";
				} else if (sourceMatch != null && sourceMatch.collectedAt().equals(item.collectedAt())
						&& !sourceMatch.recordHash().equals(item.recordHash())) {
					action = "REVIEW";
					reviewReason = "SOURCE_TIMESTAMP_CONFLICT";
				} else if (sourceMatch != null && sourceMatch.recordHash().equals(item.recordHash())) {
					action = "SKIP";
				} else if (sourceMatch != null && item.sku() != null
						&& !sourceMatch.sku().equalsIgnoreCase(item.sku())) {
					action = "REVIEW";
					reviewReason = "SOURCE_IDENTITY_CHANGED";
				} else if (sourceMatch != null && repository.hasConflictingSpec(sourceMatch.variantId(),
						feed.sourceKey(), item.specifications())) {
					action = "REVIEW";
					reviewReason = "LIVE_SPEC_CONFLICT";
				} else if (sourceMatch != null) {
					action = "UPDATE";
				} else if (item.sku() != null && repository.findVariantIdBySku(item.sku()) != null) {
					action = "REVIEW";
					reviewReason = "SKU_COLLISION";
				} else {
					action = "ADD";
				}
			}
			plan.add(new PreparedItem(item, action, reviewReason));
		}
		return repository.savePreview(feed.sourceKey(), feed.location(), feed.contentHash(),
				feed.collectedAt(), List.copyOf(plan));
	}

	public CatalogApprovalManifest loadApproval(String location) {
		return source.loadApproval(required(location, "approvalLocation")).manifest();
	}

	@Transactional
	public CatalogImportResult importApproved(long batchId, CatalogApprovalManifest manifest) {
		if (batchId <= 0) {
			throw new IllegalArgumentException("batchId must be positive");
		}
		Objects.requireNonNull(manifest, "manifest");
		BatchState batch = repository.lockBatch(batchId);
		if (!batch.sourceKey().equals(manifest.sourceKey()) || !batch.contentHash().equals(manifest.contentHash())) {
			throw new IllegalArgumentException("Approval manifest does not belong to this immutable source batch");
		}
		approvalPolicy.validate(manifest);
		validateNormalizationVersion(batch);
		validateReviewTime(batch, manifest);
		if ("IMPORTED".equals(batch.status())) {
			return repository.importedResult(batch, true);
		}
		if (!"PREVIEWED".equals(batch.status())) {
			throw new IllegalStateException("Only a PREVIEWED batch can be imported");
		}
		Map<String, CatalogApprovalManifest.Approval> approvals = new LinkedHashMap<>();
		for (CatalogApprovalManifest.Approval approval : manifest.approvals()) {
			if (approval.sourceItemKey() == null || approvals.putIfAbsent(approval.sourceItemKey(), approval) != null) {
				throw new IllegalArgumentException("Approval sourceItemKey values must be unique and non-null");
			}
		}

		int added = 0;
		int updated = 0;
		int review = batch.reviewCount();
		List<CatalogImportPreview.PreviewItem> stagedItems = new ArrayList<>(repository.loadItems(batchId));
		stagedItems.sort(java.util.Comparator.comparing(CatalogImportPreview.PreviewItem::sourceItemKey,
				java.util.Comparator.nullsLast(String::compareTo)));
		for (CatalogImportPreview.PreviewItem staged : stagedItems) {
			if ("REVIEW".equals(staged.action()) || "SKIP".equals(staged.action())) {
				repository.markNotApproved(staged.itemId());
				continue;
			}
			CatalogApprovalManifest.Approval approval = approvals.get(staged.sourceItemKey());
			if (approval == null || !approval.approved()) {
				repository.markNotApproved(staged.itemId());
				review++;
				continue;
			}
			validateApproval(staged, approval, false);
			ApplyItemResult applied = repository.applyItem(batchId, batch.sourceKey(), staged, approval);
			if (!applied.applied()) {
				review++;
				continue;
			}
			if ("ADD".equals(staged.action())) {
				repository.recordCommercialDecision(batchId, applied.variantId(), manifest, approval, false);
			}
			if ("ADD".equals(staged.action())) added++; else updated++;
		}
		return repository.completeBatch(batch, added, updated, batch.skipCount(), review);
	}

	/** Explicit commercial action, separate from feed updates and technical verification. */
	@Transactional
	public int approveCommerce(long batchId, CatalogApprovalManifest manifest) {
		BatchState batch = repository.lockBatch(batchId);
		if (!batch.sourceKey().equals(manifest.sourceKey()) || !batch.contentHash().equals(manifest.contentHash())) {
			throw new IllegalArgumentException("Approval manifest does not belong to this immutable source batch");
		}
		approvalPolicy.validate(manifest);
		validateNormalizationVersion(batch);
		validateReviewTime(batch, manifest);
		if (!"PRODUCTION".equals(manifest.purpose()) || !"IMPORTED".equals(batch.status())) {
			throw new IllegalArgumentException("approve-commerce requires an imported batch and PRODUCTION review");
		}
		Map<String, CatalogImportPreview.PreviewItem> items = new HashMap<>();
		repository.loadItems(batchId).forEach(item -> items.put(item.sourceItemKey(), item));
		java.util.Set<String> seen = new java.util.HashSet<>();
		int count = 0;
		for (var approval : manifest.approvals().stream()
				.sorted(java.util.Comparator.comparing(CatalogApprovalManifest.Approval::sourceItemKey)).toList()) {
			if (!seen.add(approval.sourceItemKey()) || !items.containsKey(approval.sourceItemKey())) {
				throw new IllegalArgumentException("Unknown or duplicate commercial sourceItemKey");
			}
			if (!approval.approved()) continue;
			var item = items.get(approval.sourceItemKey());
			if ("REVIEW".equals(item.action())) throw new IllegalArgumentException("Quality REVIEW cannot be bypassed by commercial approval");
			validateApproval(item, approval, true);
			repository.approveCommerce(batchId, batch.sourceKey(), item, manifest, approval);
			count++;
		}
		return count;
	}

	private static void validateReviewTime(BatchState batch, CatalogApprovalManifest manifest) {
		if ("PRODUCTION".equals(manifest.purpose()) && manifest.reviewedAt().isBefore(batch.collectedAt())) {
			throw new IllegalArgumentException("Commercial review cannot predate source collection");
		}
	}

	private static void validateNormalizationVersion(BatchState batch) {
		if (!CatalogImportNormalizer.VERSION.equals(batch.normalizationVersion())) {
			throw new IllegalArgumentException("Legacy normalization batch requires a new preview under " + CatalogImportNormalizer.VERSION);
		}
	}

	private static void validateApproval(CatalogImportPreview.PreviewItem staged,
			CatalogApprovalManifest.Approval approval, boolean commerce) {
		if (staged.normalized().sku() != null && approval.assignedSku() != null
				&& !staged.normalized().sku().equalsIgnoreCase(approval.assignedSku())) {
			throw new IllegalArgumentException("Approval cannot replace a source SKU: " + staged.sourceItemKey());
		}
		if (!commerce && "UPDATE".equals(staged.action())) {
			return;
		}
		BigDecimal price = approval.price();
		if (price == null || price.signum() < 0 || approval.warrantyMonths() == null || approval.warrantyMonths() < 0
				|| approval.active() == null) {
			throw new IllegalArgumentException("New SKU commercial approval is incomplete: " + staged.sourceItemKey());
		}
		if (approval.salePrice() != null
				&& (approval.salePrice().signum() < 0 || approval.salePrice().compareTo(price) > 0)) {
			throw new IllegalArgumentException("salePrice must be between zero and price");
		}
		if (staged.normalized().sku() == null
				&& (approval.assignedSku() == null || approval.assignedSku().isBlank())) {
			throw new IllegalArgumentException("An approved source record without SKU needs assignedSku");
		}
	}

	private static String required(String value, String name) {
		if (value == null || value.isBlank()) {
			throw new IllegalArgumentException(name + " is required");
		}
		return value.trim();
	}

	private static String append(String existing, String reason) {
		return existing == null ? reason : existing + ';' + reason;
	}
}
