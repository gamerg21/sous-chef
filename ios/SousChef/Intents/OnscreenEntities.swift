import AppIntents
import SwiftData
import SwiftUI

extension View {
    /// Tells Siri which kitchen items a list or grid shows, so it can answer
    /// about "the second one" or "the milk". SwiftUI reports each row by its
    /// `ForEach` identity, the model's persistent ID, which `ids` maps to the
    /// entity's.
    func appEntityRows<Entity: AppEntity>(_ type: Entity.Type, ids: [PersistentIdentifier: UUID]) -> some View where Entity.ID == UUID {
        appEntityIdentifier(forSelectionType: PersistentIdentifier.self) { row in
            ids[row].map { EntityIdentifier(for: Entity.self, identifier: $0) }
        }
    }
}

extension Sequence {
    /// Persistent ID to entity ID, for `appEntityRows`.
    func entityIDs(_ uuid: (Element) -> UUID) -> [PersistentIdentifier: UUID] where Element: PersistentModel {
        Dictionary(map { ($0.persistentModelID, uuid($0)) }, uniquingKeysWith: { first, _ in first })
    }
}
