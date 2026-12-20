package com.oddbitlab.hox.files

import com.oddbitlab.hox.speech.ImportedModel
import com.oddbitlab.hox.speech.ModelImportJob
import com.oddbitlab.hox.speech.ModelJobProblem
import com.oddbitlab.hox.speech.ModelSourceDetails

internal enum class ModelPageProblem { NotReadable, WrongArchitecture, Space, ReadFailed, Busy, OldProcessor }

internal sealed interface ModelPageState {
    data object Checking : ModelPageState
    data class Review(val details: ModelSourceDetails, val variant: String) : ModelPageState
    data class Already(val details: ModelSourceDetails, val variant: String, val model: ImportedModel) : ModelPageState
    data class Copying(val name: String?, val copiedBytes: Long, val totalBytes: Long?) : ModelPageState
    data class Done(val model: ImportedModel) : ModelPageState
    data class Problem(val why: ModelPageProblem, val neededBytes: Long? = null) : ModelPageState
}

/** The exported activity's local probe plus the process-wide job. A job is followed only after this page's own tap
 * created it, so a completed or active transfer elsewhere never masquerades as this file. */
internal fun modelPageState(opened: OpenedFileModel.State, job: ModelImportJob.State, jobId: Long?,
                            chosen: ImportedModel?, busy: Boolean): ModelPageState {
    chosen?.let { return ModelPageState.Done(it) }
    if (jobId != null) when (job) {
        is ModelImportJob.State.Copying -> if (job.id == jobId)
            return ModelPageState.Copying(job.name, job.copiedBytes, job.totalBytes)
        is ModelImportJob.State.Done -> if (job.id == jobId) return ModelPageState.Done(job.model)
        is ModelImportJob.State.Failed -> if (job.id == jobId) return ModelPageState.Problem(when (job.problem) {
            ModelJobProblem.ReadFailed, ModelJobProblem.Connection -> ModelPageProblem.ReadFailed
            ModelJobProblem.NotGguf -> ModelPageProblem.NotReadable
            ModelJobProblem.WrongArchitecture -> ModelPageProblem.WrongArchitecture
            ModelJobProblem.Space -> ModelPageProblem.Space
            ModelJobProblem.OldProcessor -> ModelPageProblem.OldProcessor
            ModelJobProblem.Server, ModelJobProblem.PrivateFile, ModelJobProblem.TooLarge, ModelJobProblem.Checksum -> ModelPageProblem.NotReadable
        }, job.neededBytes)
        else -> Unit
    }
    if (busy) return ModelPageState.Problem(ModelPageProblem.Busy)
    return when (opened) {
        OpenedFileModel.State.Checking, OpenedFileModel.State.Words -> ModelPageState.Checking
        is OpenedFileModel.State.Model -> if (opened.probe.already != null)
            ModelPageState.Already(opened.probe.details, opened.probe.info.variant, opened.probe.already)
        else ModelPageState.Review(opened.probe.details, opened.probe.info.variant)
        is OpenedFileModel.State.Problem -> ModelPageState.Problem(when (opened.why) {
            OpenedFileProblem.ReadFailed -> ModelPageProblem.ReadFailed
            OpenedFileProblem.NotReadable -> ModelPageProblem.NotReadable
            OpenedFileProblem.WrongArchitecture -> ModelPageProblem.WrongArchitecture
            OpenedFileProblem.OldProcessor -> ModelPageProblem.OldProcessor
        })
    }
}
