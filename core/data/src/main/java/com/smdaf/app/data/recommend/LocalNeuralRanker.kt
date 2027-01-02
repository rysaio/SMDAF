package com.smdaf.app.data.recommend

import com.smdaf.app.domain.LocalDiscoverFeedback
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sign
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * 端侧轻量混合在线排序模型（~320 KB 内存，<2 ms / 300 候选，线程安全）：
 * FTRL-Proximal Wide 稀疏记忆 + 共享 16 维哈希嵌入 2 阶 FM + 正负行为池化残差 MLP (32->16->1)
 * + 对角折扣 Thompson Sampling 探索 + D2Q 时长去偏奖励 + 会话 BPR + 128 条 DER++ 防遗忘回放。
 */
data class RankScore(
    val score: Float,
    val probability: Float,
    val logit: Float,
    val explorationBonus: Float,
    val embedding: FloatArray,
)

class LocalNeuralRanker(
    private val random: Random = Random.Default,
) {
    private class ReplayItem(
        val f: HashedFeatures,
        val dense: FloatArray,
        val y: Float,
        val oldLogit: Float,
        val weight: Float,
    )

    // Wide FTRL-Proximal (8,192 buckets)
    private val wLin = FloatArray(LIN_B)
    private val zLin = FloatArray(LIN_B)
    private val nLin = FloatArray(LIN_B)
    private var bLin = 0f; private var bzLin = 0f; private var bnLin = 0f

    // Shared Hashed Embeddings (2,048 x 16) + AdaGrad
    private val emb = FloatArray(EMB_B * DIM) { ((it * 2654435761L).toInt() % 1000) * 0.00012f }
    private val embG2 = FloatArray(EMB_B * DIM) { 0.05f }

    // Tiny MLP: input 32 ([eCand 16, uPosDot 1, uNegDot 1, uPosCos 1, uNegCos 1, dense 12]) -> hidden 16 -> 1
    private val w1 = FloatArray(MLP_IN * MLP_H) { (((it * 73856093) xor (it * 19349663)) % 1000) * 0.00018f }
    private val b1 = FloatArray(MLP_H)
    private val w2 = FloatArray(MLP_H) { (((it + 7) * 83492791) % 1000) * 0.00025f }
    private val w1G2 = FloatArray(MLP_IN * MLP_H) { 0.05f }
    private val b1G2 = FloatArray(MLP_H) { 0.05f }
    private val w2G2 = FloatArray(MLP_H) { 0.05f }

    // Short-term EMA positive/negative behavior vectors (DIN/DFN-lite)
    private val posBehavior = FloatArray(DIM)
    private val negBehavior = FloatArray(DIM)
    private var posBehaviorWeight = 0f
    private var negBehaviorWeight = 0f

    // Diagonal Discounted Thompson Sampling precision on 16-d embedding
    private val tsDiagA = FloatArray(DIM) { 1f }

    // D2Q duration-bucket rolling completion queues (5 buckets x 32 samples)
    private val d2q = Array(FeatureHasher.DURATION_BUCKETS) { FloatArray(32) }
    private val d2qCount = IntArray(FeatureHasher.DURATION_BUCKETS)
    private val d2qHead = IntArray(FeatureHasher.DURATION_BUCKETS)

    // Compact DER++ replay ring buffer (128 samples)
    private val replay = ArrayList<ReplayItem>(REPLAY_CAP)
    private var replayCursor = 0

    @Volatile
    var observationCount: Long = 0L
        private set

    @Synchronized
    fun hybridEmbedding(f: HashedFeatures): FloatArray {
        val e = poolEmb(f)
        FeatureHasher.l2Normalize(e)
        val sem = FeatureHasher.semanticVector(f)
        val nw = if (observationCount >= 5L) 0.35f else 0.12f
        val sw = sqrt(1f - nw * nw)
        return FloatArray(DIM + sem.size) { i -> if (i < DIM) e[i] * nw else sem[i - DIM] * sw }.also(FeatureHasher::l2Normalize)
    }

    fun priorWeight(nObs: Long = observationCount): Float = 1.15f / (1f + nObs.coerceAtLeast(0L) / 35f)

    @Synchronized
    fun sampleExplorationVector(scale: Float = 0.22f): FloatArray =
        FloatArray(DIM) { i -> nextGaussian() * scale / sqrt(tsDiagA[i].coerceAtLeast(0.25f)) }

    @Synchronized
    fun score(
        f: HashedFeatures,
        dense: FloatArray,
        conceptCosine: Float = 0f,
        explorationVec: FloatArray? = null,
    ): RankScore {
        val (logit, eCand, _) = forward(f, dense)
        val prior = priorWeight() * conceptCosine.coerceIn(-1f, 1f)
        var bonus = 0f
        if (explorationVec != null) {
            for (i in 0 until DIM) bonus += explorationVec[i] * eCand[i]
            bonus = bonus.coerceIn(-1.2f, 1.2f)
        }
        val total = (logit + prior + bonus).let { if (it.isFinite()) it.coerceIn(-12f, 12f) else 0f }
        val prob = sigmoid(total)
        return RankScore(prob * 100f, prob, if (logit.isFinite()) logit else 0f, if (bonus.isFinite()) bonus else 0f, eCand)
    }

    @Synchronized
    fun computeD2qReward(
        watchedSec: Float,
        durationSec: Long,
        liked: Boolean = false,
        favorited: Boolean = false,
        disliked: Boolean = false,
        localFeedback: LocalDiscoverFeedback = LocalDiscoverFeedback.NONE,
        recordSample: Boolean = true,
    ): Float {
        if (disliked || localFeedback == LocalDiscoverFeedback.DISLIKE) return 0f
        if (liked || favorited || localFeedback == LocalDiscoverFeedback.LIKE) return 1f
        if (watchedSec < 3f || (durationSec > 15L && watchedSec < 5f)) return 0.05f
        val comp = (watchedSec / durationSec.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
        val b = FeatureHasher.durationBucket(durationSec)
        val prior = sigmoid(5f * (comp - D2Q_MEDIAN_PRIOR[b]))
        val cnt = d2qCount[b]
        val q = if (cnt > 0) {
            var le = 0; val arr = d2q[b]
            for (i in 0 until cnt) if (arr[i] <= comp) le++
            val wEmp = (cnt / 16f).coerceIn(0f, 0.8f)
            (1f - wEmp) * prior + wEmp * ((le + 0.5f) / (cnt + 1f))
        } else prior
        if (recordSample) {
            d2q[b][d2qHead[b]] = comp
            d2qHead[b] = (d2qHead[b] + 1) % 32
            if (d2qCount[b] < 32) d2qCount[b]++
        }
        return (0.85f * q + 0.15f * comp).coerceIn(0.05f, 0.98f)
    }

    @Synchronized
    fun observeInteraction(
        f: HashedFeatures,
        dense: FloatArray,
        label: Float,
        weight: Float = 1f,
        skippedAbove: List<Pair<HashedFeatures, FloatArray>> = emptyList(),
    ) {
        val y = label.coerceIn(0f, 1f)
        val w = weight.coerceIn(0.1f, 3.5f)
        val d = padDense(dense)

        val (logit, eCand, hAct) = forward(f, d)
        backward(f, d, eCand, hAct, (sigmoid(logit) - y) * w, 1f)

        // Cascading BPR against skipped impressions above clicked item
        if (y >= 0.6f && skippedAbove.isNotEmpty()) {
            for ((negF, negD) in skippedAbove.take(3)) {
                val nd = padDense(negD)
                val (posL, posE, posH) = forward(f, d)
                val (negL, negE, negH) = forward(negF, nd)
                val g = sigmoid(negL - posL) * 0.35f * w
                backward(f, d, posE, posH, -g, 0.7f)
                backward(negF, nd, negE, negH, g, 0.7f)
            }
        }

        // DER++ continual replay (6 samples)
        if (replay.isNotEmpty()) {
            val k = minOf(6, replay.size)
            repeat(k) {
                val r = replay[random.nextInt(replay.size)]
                val (rl, re, rh) = forward(r.f, r.dense)
                val gDer = (0.35f * (rl - r.oldLogit) + 0.50f * (sigmoid(rl) - r.y)) * r.weight
                backward(r.f, r.dense, re, rh, gDer, 0.5f)
            }
        }
        val rec = ReplayItem(f, d, y, logit, w)
        if (replay.size < REPLAY_CAP) replay += rec else { replay[replayCursor] = rec; replayCursor = (replayCursor + 1) % REPLAY_CAP }

        // Update behavior EMAs & diagonal TS precision
        if (y >= 0.6f) {
            posBehaviorWeight = posBehaviorWeight * 0.90f + w
            val a = (w / posBehaviorWeight).coerceIn(0.08f, 0.5f)
            for (i in 0 until DIM) posBehavior[i] = posBehavior[i] * (1f - a) + eCand[i] * a
        } else if (y <= 0.3f) {
            negBehaviorWeight = negBehaviorWeight * 0.85f + w
            val a = (w / negBehaviorWeight).coerceIn(0.10f, 0.5f)
            for (i in 0 until DIM) negBehavior[i] = negBehavior[i] * (1f - a) + eCand[i] * a
        }
        for (i in 0 until DIM) tsDiagA[i] = (0.98f * tsDiagA[i] + 0.02f + w * eCand[i] * eCand[i]).coerceIn(0.25f, 500f)
        observationCount++
    }

    @Synchronized
    fun saveTo(file: File) {
        val parent = file.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        DataOutputStream(BufferedOutputStream(tmp.outputStream())).use { out ->
            out.writeInt(MAGIC); out.writeLong(observationCount)
            out.writeFloat(bLin); out.writeFloat(bzLin); out.writeFloat(bnLin)
            writeFloats(out, wLin); writeFloats(out, zLin); writeFloats(out, nLin)
            writeFloats(out, emb); writeFloats(out, embG2)
            writeFloats(out, w1); writeFloats(out, b1); writeFloats(out, w2)
            writeFloats(out, posBehavior); writeFloats(out, negBehavior)
            out.writeFloat(posBehaviorWeight); out.writeFloat(negBehaviorWeight)
            writeFloats(out, tsDiagA)
        }
        if (!tmp.renameTo(file)) { tmp.copyTo(file, overwrite = true); tmp.delete() }
    }

    @Synchronized
    fun loadFrom(file: File): Boolean {
        if (!file.exists() || file.length() < 16L) return false
        return runCatching {
            val tWLin = FloatArray(LIN_B); val tZLin = FloatArray(LIN_B); val tNLin = FloatArray(LIN_B)
            val tEmb = FloatArray(EMB_B * DIM); val tEmbG2 = FloatArray(EMB_B * DIM)
            val tW1 = FloatArray(MLP_IN * MLP_H); val tB1 = FloatArray(MLP_H); val tW2 = FloatArray(MLP_H)
            val tPosB = FloatArray(DIM); val tNegB = FloatArray(DIM); val tTsA = FloatArray(DIM)
            var tObs: Long; var tBLin: Float; var tBzLin: Float; var tBnLin: Float
            var tPosW: Float; var tNegW: Float
            DataInputStream(BufferedInputStream(file.inputStream())).use { inp ->
                if (inp.readInt() != MAGIC) return false
                tObs = inp.readLong().coerceAtLeast(0L)
                tBLin = inp.readFloat().finiteOr(0f)
                tBzLin = inp.readFloat().finiteOr(0f)
                tBnLin = inp.readFloat().finiteOr(0f).coerceAtLeast(0f)
                readFloats(inp, tWLin); readFloats(inp, tZLin); readFloats(inp, tNLin, minVal = 0f)
                readFloats(inp, tEmb); readFloats(inp, tEmbG2, minVal = 1e-4f)
                readFloats(inp, tW1); readFloats(inp, tB1); readFloats(inp, tW2)
                readFloats(inp, tPosB); readFloats(inp, tNegB)
                tPosW = inp.readFloat().finiteOr(0f).coerceAtLeast(0f)
                tNegW = inp.readFloat().finiteOr(0f).coerceAtLeast(0f)
                readFloats(inp, tTsA, minVal = 0.25f, maxVal = 500f)
            }
            observationCount = tObs; bLin = tBLin; bzLin = tBzLin; bnLin = tBnLin
            tWLin.copyInto(wLin); tZLin.copyInto(zLin); tNLin.copyInto(nLin)
            tEmb.copyInto(emb); tEmbG2.copyInto(embG2)
            tW1.copyInto(w1); tB1.copyInto(b1); tW2.copyInto(w2)
            tPosB.copyInto(posBehavior); tNegB.copyInto(negBehavior)
            posBehaviorWeight = tPosW; negBehaviorWeight = tNegW
            tTsA.copyInto(tsDiagA)
            true
        }.getOrElse { reset(); false }
    }

    @Synchronized
    fun reset() {
        wLin.fill(0f); zLin.fill(0f); nLin.fill(0f); bLin = 0f; bzLin = 0f; bnLin = 0f
        for (i in emb.indices) emb[i] = ((i * 2654435761L).toInt() % 1000) * 0.00012f
        embG2.fill(0.05f)
        for (i in w1.indices) w1[i] = (((i * 73856093) xor (i * 19349663)) % 1000) * 0.00018f
        b1.fill(0f)
        for (i in w2.indices) w2[i] = (((i + 7) * 83492791) % 1000) * 0.00025f
        w1G2.fill(0.05f); b1G2.fill(0.05f); w2G2.fill(0.05f)
        posBehavior.fill(0f); negBehavior.fill(0f); posBehaviorWeight = 0f; negBehaviorWeight = 0f
        tsDiagA.fill(1f)
        d2q.forEach { it.fill(0f) }; d2qCount.fill(0); d2qHead.fill(0)
        replay.clear(); replayCursor = 0; observationCount = 0L
    }

    private fun forward(f: HashedFeatures, dense: FloatArray): Triple<Float, FloatArray, FloatArray> {
        // 1. FTRL Wide
        val linNorm = 1f / sqrt(f.linIdx.size.coerceAtLeast(1).toFloat())
        var wide = bLin
        for (i in f.linIdx.indices) wide += wLin[f.linIdx[i]] * f.linSign[i] * f.linW[i] * linNorm

        // 2. Shared Embedding + 2nd-Order FM
        val sumV = FloatArray(DIM); val sumSq = FloatArray(DIM)
        val embNorm = 1f / sqrt(f.embIdx.size.coerceAtLeast(1).toFloat())
        for (i in f.embIdx.indices) {
            val base = f.embIdx[i] * DIM; val x = f.embSign[i] * f.embW[i] * embNorm
            for (d in 0 until DIM) { val vx = emb[base + d] * x; sumV[d] += vx; sumSq[d] += vx * vx }
        }
        var fm = 0f
        for (d in 0 until DIM) fm += sumV[d] * sumV[d] - sumSq[d]
        fm *= 0.5f

        // 3. Tiny Residual MLP over [eCand(16), posDot, negDot, posCos, negCos, dense(12)]
        val x = buildMlpInput(sumV, dense)
        val h = FloatArray(MLP_H)
        var deep = 0f
        for (j in 0 until MLP_H) {
            var s = b1[j]; val row = j * MLP_IN
            for (i in 0 until MLP_IN) s += w1[row + i] * x[i]
            val act = s * sigmoid(s) // SiLU
            h[j] = act; deep += w2[j] * act
        }
        return Triple((wide + fm + deep).coerceIn(-12f, 12f), sumV, h)
    }

    private fun backward(f: HashedFeatures, dense: FloatArray, sumV: FloatArray, h: FloatArray, dLogit: Float, lrScale: Float) {
        val g = dLogit.coerceIn(-3f, 3f)
        // FTRL Wide update
        val gB = g * lrScale
        val sB = (sqrt(bnLin + gB * gB) - sqrt(bnLin)) / FTRL_ALPHA
        bzLin += gB - sB * bLin; bnLin += gB * gB
        bLin = -bzLin / ((FTRL_BETA + sqrt(bnLin)) / FTRL_ALPHA + FTRL_L2)

        val linNorm = 1f / sqrt(f.linIdx.size.coerceAtLeast(1).toFloat())
        for (i in f.linIdx.indices) {
            val idx = f.linIdx[i]; val gi = g * f.linSign[i] * f.linW[i] * linNorm * lrScale
            val ni = nLin[idx]; val si = (sqrt(ni + gi * gi) - sqrt(ni)) / FTRL_ALPHA
            zLin[idx] += gi - si * wLin[idx]; nLin[idx] = ni + gi * gi
            val zi = zLin[idx]
            wLin[idx] = if (kotlin.math.abs(zi) <= FTRL_L1) 0f else -(zi - sign(zi) * FTRL_L1) / ((FTRL_BETA + sqrt(nLin[idx])) / FTRL_ALPHA + FTRL_L2)
        }

        // MLP backprop
        val x = buildMlpInput(sumV, dense)
        val dEmb = FloatArray(DIM)
        val lr = MLP_LR * lrScale
        for (j in 0 until MLP_H) {
            val gw2 = g * h[j] + 1e-4f * w2[j]
            val dAct = g * w2[j]
            w2G2[j] += gw2 * gw2; w2[j] -= lr * gw2 / sqrt(w2G2[j])
            val row = j * MLP_IN
            var pre = b1[j]; for (i in 0 until MLP_IN) pre += w1[row + i] * x[i]
            val sp = sigmoid(pre)
            val dPre = dAct * (sp * (1f + pre * (1f - sp)))
            b1G2[j] += dPre * dPre; b1[j] -= lr * dPre / sqrt(b1G2[j])
            for (i in 0 until MLP_IN) {
                val gw1 = dPre * x[i] + 1e-4f * w1[row + i]
                val k = row + i
                if (i < DIM) dEmb[i] += dPre * w1[k]
                w1G2[k] += gw1 * gw1; w1[k] -= lr * gw1 / sqrt(w1G2[k])
            }
        }

        // Shared Embedding update (FM + MLP gradients)
        val embNorm = 1f / sqrt(f.embIdx.size.coerceAtLeast(1).toFloat())
        val eLr = EMB_LR * lrScale
        for (i in f.embIdx.indices) {
            val base = f.embIdx[i] * DIM; val xi = f.embSign[i] * f.embW[i] * embNorm
            for (d in 0 until DIM) {
                val v = emb[base + d]
                val gEmb = (g * (sumV[d] - v * xi) + dEmb[d]) * xi + 1e-4f * v
                embG2[base + d] += gEmb * gEmb
                emb[base + d] = (v - eLr * gEmb / sqrt(embG2[base + d])).coerceIn(-2f, 2f)
            }
        }
    }

    private fun poolEmb(f: HashedFeatures): FloatArray {
        val sum = FloatArray(DIM)
        val norm = 1f / sqrt(f.embIdx.size.coerceAtLeast(1).toFloat())
        for (i in f.embIdx.indices) {
            val base = f.embIdx[i] * DIM; val x = f.embSign[i] * f.embW[i] * norm
            for (d in 0 until DIM) sum[d] += emb[base + d] * x
        }
        return sum
    }

    private fun buildMlpInput(eCand: FloatArray, dense: FloatArray): FloatArray {
        val x = FloatArray(MLP_IN)
        var posDot = 0f; var negDot = 0f; var nC = 0f; var nP = 0f; var nN = 0f
        for (i in 0 until DIM) {
            x[i] = eCand[i]
            posDot += eCand[i] * posBehavior[i]; negDot += eCand[i] * negBehavior[i]
            nC += eCand[i] * eCand[i]; nP += posBehavior[i] * posBehavior[i]; nN += negBehavior[i] * negBehavior[i]
        }
        val denomP = sqrt(nC * nP).coerceAtLeast(1e-6f); val denomN = sqrt(nC * nN).coerceAtLeast(1e-6f)
        x[16] = posDot.coerceIn(-2f, 2f); x[17] = negDot.coerceIn(-2f, 2f)
        x[18] = (posDot / denomP).coerceIn(-1f, 1f); x[19] = (negDot / denomN).coerceIn(-1f, 1f)
        val dCount = minOf(dense.size, DENSE_DIM)
        for (i in 0 until dCount) x[20 + i] = dense[i].coerceIn(-2f, 2f)
        return x
    }

    private fun padDense(d: FloatArray) = if (d.size == DENSE_DIM) d.copyOf() else FloatArray(DENSE_DIM) { if (it < d.size) d[it] else 0f }
    private fun sigmoid(x: Float): Float = (1f / (1f + exp(-x.coerceIn(-16f, 16f))))
    private fun nextGaussian(): Float = (sqrt(-2.0 * ln(random.nextDouble().coerceAtLeast(1e-12))) * cos(2.0 * Math.PI * random.nextDouble())).toFloat()
    private fun Float.finiteOr(fallback: Float): Float = if (isFinite()) this else fallback
    private fun writeFloats(out: DataOutputStream, arr: FloatArray) { for (v in arr) out.writeFloat(v) }
    private fun readFloats(inp: DataInputStream, arr: FloatArray, minVal: Float = -Float.MAX_VALUE, maxVal: Float = Float.MAX_VALUE) {
        for (i in arr.indices) {
            val raw = inp.readFloat()
            arr[i] = (if (raw.isFinite()) raw else if (minVal > 0f) minVal else 0f).coerceIn(minVal, maxVal)
        }
    }

    companion object {
        const val DENSE_DIM = 12
        private const val LIN_B = FeatureHasher.LINEAR_BUCKETS
        private const val EMB_B = FeatureHasher.EMB_BUCKETS
        private const val DIM = FeatureHasher.EMB_DIM
        private const val MLP_IN = 32
        private const val MLP_H = 16
        private const val REPLAY_CAP = 128
        private const val FTRL_ALPHA = 0.14f
        private const val FTRL_BETA = 1.0f
        private const val FTRL_L1 = 0.02f
        private const val FTRL_L2 = 0.05f
        private const val MLP_LR = 0.05f
        private const val EMB_LR = 0.06f
        private const val MAGIC = 0x534D4432
        private val D2Q_MEDIAN_PRIOR = floatArrayOf(0.78f, 0.65f, 0.52f, 0.40f, 0.30f)
    }
}
