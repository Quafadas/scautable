-- Types without an obvious Scala mapping; the reader must either map them or fail clearly.
CREATE TABLE [dbo].[OtherTypes] (
    [XmlCol]         XML           NOT NULL,
    [SqlVariantCol]  SQL_VARIANT   NOT NULL,
    [HierarchyIdCol] HIERARCHYID   NOT NULL,
    [GeographyCol]   GEOGRAPHY     NOT NULL,
    [GeometryCol]    GEOMETRY      NOT NULL
);
