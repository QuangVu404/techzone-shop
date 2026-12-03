package techzone.application.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import techzone.infrastructure.CatalogImportRepository;

@Service
public class TechnicalSpecVerificationService {
	private final CatalogImportRepository repository;

	public TechnicalSpecVerificationService(CatalogImportRepository repository) {
		this.repository = repository;
	}

	/** Trusted operator context only; a future HTTP adapter must derive subject from its principal. */
	@Transactional
	public void verify(long specId, String expectedValue, String expectedUnit, String subject, String evidence) {
		if (specId <= 0 || subject == null || subject.isBlank() || evidence == null || evidence.isBlank()
				|| evidence.length() > 2000 || expectedValue == null) {
			throw new IllegalArgumentException("Technical verification needs spec, expected value, reviewer and evidence");
		}
		repository.verifyTechnicalSpec(specId, expectedValue, expectedUnit, subject, evidence);
	}
}
