# TechAPI attribution

The file `techapi-products-v1-snapshot.json` contains a selected and transformed subset of
[TechAPI](https://github.com/GetTechAPI/TechAPI) data.

- Attribution: Data from TechAPI.
- Upstream revision: `14591d15ba54e02771abe3903b20920873f0b458`.
- Data license: [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/).
- Transformation: TechZone selected 100 source records from each of `laptop`, `smartphone`,
  `monitor`, and `watch`, retained upstream identities and all `source_urls`, separated base-model
  identity from SKU configuration, normalized RAM/STORAGE to decimal GB, and added review/provenance metadata.
  A source record is not automatically a valid model, sellable SKU, or verified technical fact.
- Current normalization policy: `8B2`. Watch category mappings, Renewed/Used policy,
  ambiguous capacities, incomplete SKU configurations and source conflicts require review.
- Derived technical dataset exports retain CC BY-SA 4.0, attribution, original source URLs,
  commit SHA and a notice that TechZone changed/normalized the data.

The bundled approval manifest is SYNTHETIC_TEST: its SKU, price, warranty and activation
values are simulated and do not constitute production approval. Inventory and compatibility
are not copied from TechAPI. A normalization review cannot be bypassed by commercial approval.

The data license at the pinned commit was checked separately from the repository's code license:
[pinned data license](https://github.com/GetTechAPI/TechAPI/blob/14591d15ba54e02771abe3903b20920873f0b458/data/LICENSE.md).
TechAPI's linked images keep their own individual rights; CC BY-SA dataset licensing does
not license those images. Singular `image_url` references and any upstream image credits remain
unapproved source metadata until independently reviewed. No external image was downloaded.
The test raster is original geometric CC0 artwork, with its own license file in test resources.

Public attribution is shown in the catalog footer and `/data-sources.html`. Dataset and image
licenses do not automatically apply to the entire TechZone application source code, and no
TechAPI endorsement is implied.
