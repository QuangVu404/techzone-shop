package techzone.domain.order;

import java.util.Vector;
import techzone.domain.order.UnitAllocation;

public class ShipmentItem {
	private long _id;
	private int _quantity;
	public Shipment _shipment;
	public OrderItem _orderItem;
	public Vector<UnitAllocation> _allocations = new Vector<UnitAllocation>();
}