package ru.corvex.crm.crm;

import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Реестр адаптеров по имени вида интеграции.
 *
 * <p>Смысл в том, чтобы добавление amoCRM не потребовало правок в
 * {@link CrmSyncService}: новый {@link CrmAdapter} — это новый бин, и он
 * появится здесь сам. Порядок бинов не важен, ключ обязан быть уникальным —
 * два адаптера с одним {@code kind()} означают, что событие уйдёт дважды.</p>
 */
@Component
public class CrmAdapterRegistry {

    private final Map<String, CrmAdapter> byKind = new HashMap<>();

    public CrmAdapterRegistry(List<CrmAdapter> adaptersImpl) {
        for (CrmAdapter adapter : adaptersImpl) {
            CrmAdapter previous = byKind.put(adapter.kind(), adapter);
            if (previous != null) {
                throw new IllegalStateException(
                        "Два адаптера CRM с одним видом: " + adapter.kind());
            }
        }
    }

    /** Адаптер или {@code null}, если вид ещё не поддержан. */
    public CrmAdapter byKind(String kind) {
        return kind == null ? null : byKind.get(kind);
    }

    /** Какие виды интеграций умеет сервис — отдаётся в API настроек. */
    public List<String> kinds() {
        return byKind.keySet().stream().sorted().toList();
    }
}
