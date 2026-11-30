package com.dphonor.bydguard.ble;

import org.junit.Assert;
import org.junit.Test;

/**
 * BondCoordinator 纯逻辑单测（B 组）：
 * 覆盖「CCCD 确认后是否发起配对」「bond 状态变化如何映射（不阻断、记原因）」「reset 回滚」。
 */
public class BondCoordinatorTest {

    private static class FakeDevice implements BondCoordinator.BondDevice {
        private final int state;

        FakeDevice(int state) {
            this.state = state;
        }

        @Override
        public String getAddress() {
            return "FAKE::1";
        }

        @Override
        public int getBondState() {
            return state;
        }
    }

    private static class FakeStarter implements BondCoordinator.BondStarter {
        boolean called;

        @Override
        public boolean createBond() {
            called = true;
            return true;
        }
    }

    private static final int NONE = BondCoordinator.BOND_NONE;
    private static final int BONDING = BondCoordinator.BOND_BONDING;
    private static final int BONDED = BondCoordinator.BOND_BONDED;


    // ---- shouldInitiateBond ----

    @Test
    public void shouldInitiate_bondNone_true() {
        BondCoordinator c = new BondCoordinator();
        Assert.assertTrue(c.shouldInitiateBond(new FakeDevice(NONE), new FakeStarter()));
    }

    @Test
    public void shouldInitiate_bondBonding_true() {
        BondCoordinator c = new BondCoordinator();
        Assert.assertTrue(c.shouldInitiateBond(new FakeDevice(BONDING), new FakeStarter()));
    }

    @Test
    public void shouldInitiate_alreadyBonded_false_noReason() {
        BondCoordinator c = new BondCoordinator();
        Assert.assertFalse(c.shouldInitiateBond(new FakeDevice(BONDED), new FakeStarter()));
        Assert.assertEquals("", c.lastSkipReason());
    }

    @Test
    public void shouldInitiate_missingInjection_false_withReason() {
        BondCoordinator c = new BondCoordinator();
        Assert.assertFalse(c.shouldInitiateBond(null, new FakeStarter()));
        Assert.assertFalse(c.shouldInitiateBond(new FakeDevice(NONE), null));
        Assert.assertTrue(c.lastSkipReason().contains("跳过配对"));
    }

    // ---- onCreateBondResult ----

    @Test
    public void createBondFalse_recordsReason_notBlocking() {
        BondCoordinator c = new BondCoordinator();
        c.onCreateBondResult(false);
        Assert.assertFalse(c.isBondPending());
        Assert.assertTrue(c.lastSkipReason().contains("createBond() 返回 false"));
    }

    @Test
    public void createBondTrue_marksPending() {
        BondCoordinator c = new BondCoordinator();
        c.onCreateBondResult(true);
        Assert.assertTrue(c.isBondPending());
        Assert.assertEquals("", c.lastSkipReason());
    }

    // ---- onBondStateChanged ----

    @Test
    public void bondNone_clearsPending_recordsReason() {
        BondCoordinator c = new BondCoordinator();
        c.onCreateBondResult(true);
        Assert.assertTrue(c.isBondPending());
        c.onBondStateChanged(NONE);
        Assert.assertFalse(c.isBondPending());
        Assert.assertTrue(c.lastSkipReason().contains("BOND_NONE"));
        Assert.assertEquals(NONE, c.lastBondState());
    }

    @Test
    public void bondBonded_clearsPending_clearsReason() {
        BondCoordinator c = new BondCoordinator();
        c.onCreateBondResult(true);
        c.onBondStateChanged(BONDING);
        c.onBondStateChanged(BONDED);
        Assert.assertFalse(c.isBondPending());
        Assert.assertEquals("", c.lastSkipReason());
        Assert.assertEquals(BONDED, c.lastBondState());
    }

    @Test
    public void bondBonding_keepsPending() {
        BondCoordinator c = new BondCoordinator();
        c.onCreateBondResult(true);
        c.onBondStateChanged(BONDING);
        Assert.assertTrue(c.isBondPending());
        Assert.assertEquals(BONDING, c.lastBondState());
    }

    // ---- reset 回滚 ----

    @Test
    public void reset_clearsEverything() {
        BondCoordinator c = new BondCoordinator();
        c.onCreateBondResult(true);
        c.onBondStateChanged(BONDING);
        Assert.assertTrue(c.isBondPending());
        c.reset();
        Assert.assertFalse(c.isBondPending());
        Assert.assertEquals("", c.lastSkipReason());
        Assert.assertEquals(NONE, c.lastBondState());
    }

    // ---- 窄接口注入（胶水层适配 BluetoothDevice 用） ----

    @Test
    public void narrowInterfaces_glueLayerContract() {
        final int[] stateHolder = {NONE};
        final boolean[] bondCalled = {false};
        BondCoordinator.BondDevice dev = new BondCoordinator.BondDevice() {
            @Override
            public String getAddress() {
                return "AA:BB";
            }

            @Override
            public int getBondState() {
                return stateHolder[0];
            }
        };
        BondCoordinator.BondStarter starter = new BondCoordinator.BondStarter() {
            @Override
            public boolean createBond() {
                bondCalled[0] = true;
                return true;
            }
        };
        BondCoordinator c = new BondCoordinator();
        // shouldInitiateBond 只做判定，不代调 createBond()；实际发起由胶水层执行。
        Assert.assertTrue(c.shouldInitiateBond(dev, starter));
        Assert.assertFalse(bondCalled[0]);
        stateHolder[0] = BONDED;
        Assert.assertFalse(c.shouldInitiateBond(dev, starter));
    }
}
