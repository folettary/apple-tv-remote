package app.tvremote.core.atv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Vectors produced by the srptools package (what pyatv uses) with fixed private keys. */
class SrpTest {
    @Test
    fun matchesSrptools() {
        val b = "d058dde34fc7d216dfa65d22cc5806f3dfd7a2d37d2bce2e7fab107817139d6894e6398b539e10966a7fd8c902f3821a71bc8f377be4e8d7407c90e2887c5cfc051ecb29c326e1b5020c9e65fb2a121a295f354417cdbbd3a335c5b2f2cfc18c9759de18bd78fb4c6c76d68aebc4f9183bd41d2861fdb4f4135e66e9528b1293ae87d40035b4d783cd1a4ec6b9bc76fd35572f11640dc445be28734a0b8dc93d5264e834dac1b267a078c76e068257cb68591788e88cfd8315b17c8e18e060dc466576d511fa2bbb49a0db25af1b5205337927f1d6a55f0e06f29f07400afe774d2e9b68ab4b35e86ca90303251f9a822f1724a6959cd5cb817dc8f2024d9594f6f1a69d8b5e3ac26aa6d431efed325e7e99199fdf36052c9743c3b49c82ee373a9fead638e89545ace2d2410bd56ae86e7e0f3e29a0673a60bfcc1455ea79437321bc8091a113c0aacc879f29b0e10ad6e009302bbc209a053ee7885783012e58e9cffff11e4391a57a3c2120d28618057b05766eaa382d13274552a99214e2"
        val srp = SrpClient("Pair-Setup", "1234", "cd".repeat(32).hexToBytes())
        srp.process(b.hexToBytes(), "ef8c1d8edf0cf337".hexToBytes())
        assertEquals(
            "236208388c66ee6ae94f3f9337813d5bd293d3b73000a8a47e9826cec2f55f626da83eadd1fa99604eb964d6de79b7007b2da2bf8c85df70c5d39e97ea344398",
            srp.sessionKey.toHex(),
        )
        assertEquals(
            "249493b7e3e85d7810c7cffda8c44bee958537f26ccf7f294652602e805f9f21d84b1226209e03310c1ffbee0b8576a121b1ef0d628a1a29531dd2af4e812781",
            srp.proof.toHex(),
        )
        assertTrue(
            srp.verifyServerProof(
                "75b31ef84531c350ca438c5e9bd0d07acff884a46962942014b9c6494bd75db4fc8ef4bcf622150bb7ff2b0cd44555dffc0fc6cf984e402a6a9f7a18925fe3b7".hexToBytes(),
            ),
        )
    }
}
