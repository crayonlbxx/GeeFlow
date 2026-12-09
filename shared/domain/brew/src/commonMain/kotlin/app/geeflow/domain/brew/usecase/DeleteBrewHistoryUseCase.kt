package app.geeflow.domain.brew.usecase

import app.geeflow.data.brew.BrewHistoryRepository
import org.koin.core.annotation.Factory

@Factory
class DeleteBrewHistoryUseCase(private val history: BrewHistoryRepository) {
    operator fun invoke(id: Long) = history.deleteBrew(id)
}
