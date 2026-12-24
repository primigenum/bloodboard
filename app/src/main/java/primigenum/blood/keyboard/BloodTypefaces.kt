package primigenum.blood.keyboard

import android.content.res.Resources
import android.graphics.Typeface

/**
 * Loads the bundled OFL fonts from res/font and keeps a system fallback for every slot
 * so a missing or unreadable font file can never break the keyboard or settings.
 */
class BloodTypefaces(resources: Resources) {
    val body: Typeface = load(resources, R.font.openmono_kinky_regular, Typeface.MONOSPACE)
    val bodyMedium: Typeface = load(resources, R.font.openmono_kinky_medium, boldMonospace())
    val bodyBold: Typeface = load(resources, R.font.openmono_kinky_bold, boldMonospace())
    val condensed: Typeface = load(resources, R.font.openmono_cond_medium, boldMonospace())
    val display: Typeface = load(resources, R.font.anton_regular, Typeface.create(Typeface.SERIF, Typeface.BOLD))

    private fun load(resources: Resources, fontRes: Int, fallback: Typeface): Typeface = try {
        resources.getFont(fontRes)
    } catch (e: Resources.NotFoundException) {
        fallback
    } catch (e: RuntimeException) {
        fallback
    }

    private companion object {
        fun boldMonospace(): Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
}
