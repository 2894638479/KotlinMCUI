package io.github.u2894638479.kotlinmcui.test

import io.github.u2894638479.kotlinmcui.context.DslContext
import io.github.u2894638479.kotlinmcui.context.scaled
import io.github.u2894638479.kotlinmcui.dsl.*
import io.github.u2894638479.kotlinmcui.dsl.decorator.background
import io.github.u2894638479.kotlinmcui.dsl.ui.*
import io.github.u2894638479.kotlinmcui.image.ImageStrategy
import io.github.u2894638479.kotlinmcui.math.Color
import io.github.u2894638479.kotlinmcui.math.px
import io.github.u2894638479.kotlinmcui.modifier.*
import io.github.u2894638479.kotlinmcui.prop.getValue
import io.github.u2894638479.kotlinmcui.prop.value
import io.github.u2894638479.kotlinmcui.scroll.Scroller
import io.github.u2894638479.kotlinmcui.widget.Presets
import kotlinx.coroutines.launch

private enum class RenderScene { WORKBENCH, SETTINGS, TEXT, INVENTORY, NESTED_SCROLL, GALLERY, ACTIVITY_LIST, COLOR_EDITOR }
private val pinnedRenderScene = System.getProperty("kotlinmcui.bench.scene")?.let(RenderScene::valueOf)
private val reverseRenderScenes = System.getProperty("kotlinmcui.bench.reverse") == "true"
private val renderSceneFrames = Integer.getInteger("kotlinmcui.bench.frames",650).also { require(it > 0) }

/** Each scene gets 650 frames: 200 warmup, 400 samples, then an optional screenshot outside sampling. */
context(ctx: DslContext)
fun TestRenderScenesPage() {
    val frame = ctx.dataStore.frameIndex.toInt()
    val index = frame/renderSceneFrames
    val scene = pinnedRenderScene ?: RenderScene.entries.getOrNull(
        if(reverseRenderScenes) RenderScene.entries.lastIndex-index else index
    )
    if(scene == null) {
        if(frame == RenderScene.entries.size*renderSceneFrames) println("BENCHDONE scenes=${RenderScene.entries.size}")
        Spacer {}
        return
    }
    val tick = if(pinnedRenderScene != null) frame else frame%renderSceneFrames
    if(tick == 0) println("BENCHCASE scene=$scene frames=$renderSceneFrames")
    if(tick == renderSceneFrames-30 && System.getProperty("kotlinmcui.bench.capture") == "true") {
        stable(scene) { launch { ctx.dataStore.root.rootUtils.capture("render-scene-${scene.name.lowercase()}.png") } }
    }
    withId(scene) {
        when(scene) {
            RenderScene.WORKBENCH -> TestPage()
            RenderScene.SETTINGS -> TestSliderPage()
            RenderScene.TEXT -> TestTextPage()
            RenderScene.INVENTORY -> TestContainerPage()
            RenderScene.NESTED_SCROLL -> TestScrollPage()
            RenderScene.GALLERY -> ResourceGallery()
            RenderScene.ACTIVITY_LIST -> ActivityList(tick)
            RenderScene.COLOR_EDITOR -> TestColorPage()
        }
    }
}

context(ctx: DslContext)
private fun ResourceGallery() = Column(Modifier.padding(8.scaled)) {
    val names by static {
        listOf("dirt","stone","oak_planks","bricks","glass","obsidian",
            "crafting_table_front","furnace_front","bookshelf","diamond_block","redstone_block","emerald_block")
    }
    TextFlatten(Modifier.height(24.scaled)) { "Resource browser".emit() }
    for(row in 0 until 3) Row(Modifier.height(120.scaled)) {
        for(col in 0 until 4) withId(row*4+col) {
            val name = names[row*4+col]
            Column(Modifier.padding(6.scaled)) {
                Image(Modifier.height(64.scaled),imageResource("minecraft:textures/block/$name.png",16.px,16.px),ImageStrategy.stretch) {}
                TextFlatten(Modifier.height(16.scaled)) { name.emit() }
                Presets.Button("Open") {}
            }.background(Color(30,45,65,180))
        }
    }
}.defaultBackground()

context(ctx: DslContext)
private fun ActivityList(tick: Int) = Column(Modifier.padding(8.scaled)) {
    TextFlatten(Modifier.height(24.scaled)) { "Server activity".emit() }
    val scroll = local { 0.0 }
    val scroller = local { Scroller.empty }
    val phase = tick%400
    val target = (if(phase < 200) phase else 400-phase)*1.2
    scroller.value.rawScroll = target
    scroll.value = target
    if(tick == 190 || tick == 610) println("BENCHSCROLL tick=$tick position=${scroller.value.scroll} index=${scroller.value.scrollIndex}")
    Row {
        LazyColumn(scrollerProp = scroller,scrollProp = scroll,autoScroll = null) {
            for(i in 0 until 80) withId(i) {
                Row(Modifier.height(28.scaled).padding(3.scaled)) {
                    val icon = when(i%4) { 0 -> "stone"; 1 -> "oak_planks"; 2 -> "diamond_block"; else -> "redstone_block" }
                    Image(Modifier.size(20.scaled,20.scaled),imageResource("minecraft:textures/block/$icon.png",16.px,16.px),ImageStrategy.stretch) {}
                    Column {
                        TextFlatten { "Player ${100+i}: completed task ${i%9}".emit() }
                        TextFlatten { "Overworld - saved successfully".emit(color = Color(160,175,190)) }
                    }
                    Presets.Button("View") {}
                }.background(if(i%2 == 0) Color(30,45,65,160) else Color(20,30,45,160))
            }
        }
        ScrollBarVertical(Modifier.width(8.scaled),scroller) {}
    }
}.defaultBackground()
