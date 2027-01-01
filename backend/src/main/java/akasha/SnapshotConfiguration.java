package akasha;

import akasha.retrieval.EvidenceIndex;
import akasha.retrieval.InMemoryEvidenceIndex;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;

import java.io.IOException;
import java.nio.file.Path;

@Configuration(proxyBeanMethods = false)
public record SnapshotConfiguration(@Value("${akasha.data-dir:}") String directory) {
    public boolean lighthouse() {
        return directory.isBlank();
    }

    @Bean
    EvidenceIndex evidenceIndex() throws IOException {
        try (var progress = file("progress.json").getInputStream();
             var passages = file("passages.jsonl").getInputStream()) {
            return new InMemoryEvidenceIndex(progress, passages);
        }
    }

    private Resource file(String name) {
        return lighthouse() ? new ClassPathResource("examples/" + name)
                : new FileSystemResource(Path.of(directory).resolve(name));
    }
}
