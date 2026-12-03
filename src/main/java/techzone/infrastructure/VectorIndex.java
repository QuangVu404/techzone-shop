package techzone.infrastructure;

import java.util.List;

public interface VectorIndex {

	public java.util.List<java.lang.Long> nearest(java.lang.String aQuery, int aLimit);
}