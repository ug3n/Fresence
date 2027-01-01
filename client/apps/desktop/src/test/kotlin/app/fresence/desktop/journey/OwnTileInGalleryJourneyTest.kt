package app.fresence.desktop.journey

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import app.fresence.model.scene.KnobValue
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TilePasted
import app.fresence.model.scene.TileSetup
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.ownTileRef
import java.awt.Color
import kotlin.math.roundToInt
import kotlin.test.Test

private const val PUPPY = """
tile({
 api:2,
 name:"Puppy",
 look:"own",
 knobs:{snow:{label:"s",value:true},fur:{label:"f",choice:["a","b"],value:"a"}},
 state:{wink:false},
 sample:{wink:false},
 on:{pet:{label:"Pet",run:s=>({wink:!s.wink})}},
 render({w,h,data,knobs}){
   const nodes=[]
   const cream="#fff5df", gold=knobs.fur==="a"
   const fur=gold?"#f5c682":"#ffebc8", ear=gold?"#bf7136":"#dcaa72"
   function oval(id,x,y,a,b,fill){ nodes.push(shape("circle",x,y,[a,b],{id,fill})) }
   function form(id,d,fill){ nodes.push(path(d,0,0,{id,fill})) }
   form("chest","M-47 63 Q-45 22 0 20 Q45 22 47 63Z",fur)
   form("scarf","M-27 27 Q0 36 27 27 C39 24 40 41 30 44 Q0 55 -30 44 C-40 41 -39 24 -27 27Z","#126452")
   for(const side of [-1,1]){
     nodes.push(group(31*side,4,[shape("oval",0,0,[23,46],{id:"flop"+side,fill:ear})],{id:"ear"+side,rotate:-side*23}))
   }
   form("head","M0 -29 C-27 -29 -33 -11 -31 10 Q-30 36 0 36 Q30 36 31 10 C33 -11 27 -29 0 -29Z",fur)
   oval("snout",0,20,37,26,cream)
   for(const side of [-1,1]){
     if(data.wink&&side===1) form("wink","M8 8 Q14 -2 21 8 Q22 11 19 10 Q14 7 10 10 Q7 11 8 8Z","#291811")
     else oval("eye"+side,14*side,5,7.5,9,"#291811")
   }
   form("nose","M-8 16 Q-8 12 0 12 Q8 12 8 16 Q7 23 0 24 Q-7 23 -8 16Z","#291811")
   form("cap","M-29 -18 Q-19 -52 8 -50 Q29 -50 39 -16 L28 -17 L18 -29 L24 -15Z","#ff4932")
   form("brim","M-31 -23 Q0 -19 25 -21 Q33 -20 30 -7 Q28 -3 21 -4 Q-5 -3 -31 -7 Q-38 -9 -35 -19 Q-34 -23 -31 -23Z",cream)
   oval("pom",37,-13,19,19,cream)
   const scale=h/106
   const scene=[]
   if(knobs.snow){
     for(let i=0;i<Math.ceil(w/17);i++){
       scene.push(shape("circle",8+i*17,(i*37+12)%h,3+i%3,{id:"snow"+i,fill:cream,alpha:0.73}))
     }
   }
   scene.push(group(w/2,h/2,nodes,{id:"puppy",scale,rotate:data.wink?-7:0}))
   return {plate:"#cf2815",nodes:scene,tap:"pet"}
 }
})
"""
private val PuppyScarf = Color(0x126452)
private const val SCARF_SHARE = 0.05
private const val CELL_PART = 0.9f
private val YourOwnTab = hasContentDescription("Your own") and hasClickAction()
private val PuppyOffer = hasText("Puppy") and hasClickAction()

class OwnTileInGalleryJourneyTest {
    @Test
    fun aMadeTileIsDrawnInItsGalleryCellBeforeAndAfterItIsOnTheCard() = journey("a made tile in the gallery", computer("ann")) { (ann) ->
        ann.opensTheApp()
        val puppy = ann.makes(PUPPY)
        listOf("One", "Two", "Three").forEach { ann.makes("tile({ api: 2, name: \"$it\", sample: {}, render: () => [text(\"$it\", 0, 0, 12)] });") }
        ann.opensTheGallery()
        ann.seesThePuppyDrawn("before it is on the card")
        ann.putsThePuppyOnTheCard(puppy)
        ann.seesThePuppyDrawn("beside the card with it")
        ann.petsThePuppy(puppy)
        ann.seesThePuppyDrawn("after a pet")
        ann.setsUpThePuppy(puppy)
        ann.seesThePuppyDrawn("with other knobs")
        ann.leavesTheEditor()
        ann.opensTheGallery()
        ann.seesThePuppyDrawn("in the editor opened again")
        ann.leavesTheEditor()
        ann.restartsTheApp()
        ann.opensTheGallery()
        ann.seesThePuppyDrawn("after a cold start")
    }
}

internal fun Device.makes(code: String): String = step("makes a tile") {
    engine {
        customTiles.newCustomTile().also { tile ->
            val pasted = customTiles.pasteTile(tile, "```js\n$code\n```")
            check(pasted is TilePasted.Added) { "not added: $pasted" }
        }
    }
}

internal fun Device.opensTheGallery() {
    opensTheEditor()
    step("opens the gallery") { press(YourOwnTab) }
}

private fun Device.putsThePuppyOnTheCard(tile: String) = step("puts the puppy on the card") {
    press(PuppyOffer)
    await("the puppy on the card") {
        val layout = model.me?.content?.main_card?.layout
        layout?.let { it.row + it.detail }.orEmpty().any { it.ownTileRef?.element == TILE_PREFIX + tile }
    }
}

private fun Device.petsThePuppy(tile: String) = step("pets the puppy") {
    engine { checkNotNull(customTiles.actOnTile(tile, "pet")) { "the pet did nothing" } }
}

private fun Device.setsUpThePuppy(tile: String) = step("sets up the puppy") {
    val knobs = mapOf("fur" to KnobValue.Word("b"), "snow" to KnobValue.Flag(false))
    engine { customTiles.placeTile(TileLook(tile, null, TileSize(2, 2), null, TileSetup(knobs)), emptyList()) }
}

private fun Device.seesThePuppyDrawn(moment: String) = step("sees the puppy drawn in the gallery $moment") {
    await("the drawn puppy") { shows(PuppyOffer) && cellOfThePuppy().share(PuppyScarf) > SCARF_SHARE }
}

private fun Device.cellOfThePuppy() = picture().let { whole ->
    val center = centerOf(PuppyOffer)
    val side = (widthOf(PuppyOffer) * CELL_PART).roundToInt()
    whole.getSubimage(center.x.roundToInt() - side / 2, center.y.roundToInt() - side / 2, side, side)
}
